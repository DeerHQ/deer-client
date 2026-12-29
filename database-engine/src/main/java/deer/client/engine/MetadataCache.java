package deer.client.engine;

import deer.client.db.IndexDef;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * I metadati di una connessione, letti una volta e condivisi da chi li
 * chiede:
 *
 * <ul>
 *   <li>il modello degli schemi (tabelle con colonne e chiavi), per le schede
 *       dell'editor, l'editor SQL delle celle e l'analisi: due schede sullo
 *       stesso profilo leggono il catalogo una volta sola;</li>
 *   <li>le liste dei figli dei nodi del navigator ({@link #roots} e
 *       {@link #children}), una per nodo: due finestre, o una seconda
 *       apertura dello stesso nodo, non rileggono dal database;</li>
 *   <li>gli indici delle singole tabelle, quando li chiede il linter.</li>
 * </ul>
 *
 * <p>Le regole sono le stesse per tutte le letture:
 *
 * <ul>
 *   <li>Due richieste della stessa cosa mentre la prima è in volo ricevono
 *       lo stesso future: una sola lettura.</li>
 *   <li>Una lettura fallita non resta in memoria: la prossima richiesta riprova.</li>
 *   <li>{@link #invalidate()} dimentica tutto, per esempio dopo un DDL eseguito
 *       da Deer Client o dopo «Aggiorna» sulla connessione.
 *       {@link #invalidate(MetaNode)} dimentica solo un nodo e ciò che gli sta
 *       sotto, per «Aggiorna» su quel nodo. Tutte e due fanno crescere
 *       {@link #generation()}: chi tiene copie proprie sa che sono vecchie.</li>
 *   <li>Una lettura in volo quando si invalida arriva a chi la aspettava, ma
 *       non resta in memoria.</li>
 *   <li>Ciò che è stato letto da più dell'età massima si rilegge alla
 *       richiesta dopo: copre i DDL fatti da altri client. L'età massima è
 *       {@link #MAX_AGE} se chi crea la cache non ne sceglie un'altra; si
 *       può dare come fornitore, letto a ogni richiesta, così una scelta
 *       nuova vale anche per ciò che è già in memoria. Un'età zero vuol dire
 *       che nulla scade da solo ({@link #NEVER}). L'età si conta da quando la
 *       lettura è finita. Chi tiene copie proprie chiede con {@link #readAt} e
 *       {@link #expired(long)} se la sua è vecchia.</li>
 *   <li>Si tengono al massimo {@link #MAX_SCHEMAS} schemi e liste per
 *       {@link #MAX_NODES} nodi in tutto; esce ciò che è stato usato meno di
 *       recente.</li>
 * </ul>
 *
 * <p>Non usa JavaFX e non apre connessioni: legge con la funzione che riceve,
 * di solito un metodo di {@link MetadataService}.
 */
public final class MetadataCache {
    /** Dopo quanto tempo una lettura si ripete, se chi crea la cache non sceglie. */
    public static final Duration MAX_AGE = Duration.ofMinutes(10);
    /**
     * L'età massima che vuol dire «non scade mai»: ciò che è stato letto resta
     * finché non lo toglie un'invalidazione o il limite di spazio. Vale lo
     * stesso un'età negativa.
     */
    public static final Duration NEVER = Duration.ZERO;
    /** Quanti schemi al massimo per connessione. */
    public static final int MAX_SCHEMAS = 64;
    /**
     * Quanti nodi del navigator al massimo per connessione, sommando le liste;
     * ogni lista conta uno in più dei suoi nodi.
     */
    public static final int MAX_NODES = 200_000;

    private record Key(String catalog, String schema) {}

    /**
     * La chiave di una lista di figli: il nodo padre, {@code null} per i nodi
     * di primo livello, e se gli oggetti di sistema erano compresi.
     */
    private record NodeKey(boolean systemObjects, MetaNode parent) {}

    /** Una lettura, in volo o finita. Il peso cambia solo dentro il lucchetto del suo deposito. */
    private static final class Slot<V> {
        final Read<V> future = new Read<>();
        int weight = 1;
        /** I nomi delle tabelle di uno schema, se arrivano prima del resto; per le liste di nodi resta vuoto. */
        final CompletableFuture<List<MetaNode>> names = new CompletableFuture<>();
    }

    /** Il risultato di una lettura, con l'ora in cui è finita: scritta prima di completarlo. */
    private static final class Read<V> extends CompletableFuture<V> {
        volatile long finishedAt;
    }

    /** Un deposito con richieste in volo condivise, età massima e limite di peso. */
    private final class Store<K, V> {
        private final LinkedHashMap<K, Slot<V>> slots = new LinkedHashMap<>(16, 0.75f, true);
        private final long maxWeight;
        private final ToIntFunction<V> weigher;
        private final Function<V, V> freeze;
        private final AtomicInteger reads = new AtomicInteger();
        private long weight;

        Store(long maxWeight, ToIntFunction<V> weigher, Function<V, V> freeze) {
            this.maxWeight = maxWeight;
            this.weigher = weigher;
            this.freeze = freeze;
        }

        Slot<V> get(K key, Function<Slot<V>, CompletableFuture<V>> loader) {
            Slot<V> slot;
            synchronized (slots) {
                Slot<V> found = slots.get(key);
                long now = clock.getAsLong();
                // Una lettura in volo non scade: chi arriva dopo aspetta quella.
                if (found != null && !(found.future.isDone() && expired(found.future.finishedAt, now))) {
                    return found;
                }
                slot = new Slot<>();
                Slot<V> old = slots.put(key, slot);
                weight += slot.weight - (old == null ? 0 : old.weight);
                evict(slot);
            }
            reads.incrementAndGet();
            CompletableFuture<V> read;
            try {
                read = loader.apply(slot);
            } catch (RuntimeException e) {
                read = CompletableFuture.failedFuture(e);
            }
            read.whenComplete((value, error) -> {
                V frozen = null;
                Throwable failure = error;
                if (failure == null) {
                    try {
                        frozen = freeze.apply(value);
                    } catch (RuntimeException e) {
                        failure = e;
                    }
                }
                synchronized (slots) {
                    // Se intanto la cache è stata svuotata, il risultato non resta.
                    if (slots.get(key) == slot) {
                        if (failure != null) {
                            slots.remove(key);
                            weight -= slot.weight;
                        } else {
                            int w = Math.max(1, weigher.applyAsInt(frozen));
                            weight += w - slot.weight;
                            slot.weight = w;
                            evict(slot);
                        }
                    }
                }
                slot.future.finishedAt = clock.getAsLong();
                if (failure != null) {
                    slot.future.completeExceptionally(failure);
                } else {
                    slot.future.complete(frozen);
                }
            });
            return slot;
        }

        /** Toglie dal meno usato finché il peso rientra; {@code keep} resta comunque. */
        private void evict(Slot<V> keep) {
            Iterator<Map.Entry<K, Slot<V>>> it = slots.entrySet().iterator();
            while (weight > maxWeight && it.hasNext()) {
                Slot<V> eldest = it.next().getValue();
                if (eldest != keep) {
                    it.remove();
                    weight -= eldest.weight;
                }
            }
        }

        void removeIf(Predicate<K> gone) {
            synchronized (slots) {
                Iterator<Map.Entry<K, Slot<V>>> it = slots.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<K, Slot<V>> e = it.next();
                    if (gone.test(e.getKey())) {
                        it.remove();
                        weight -= e.getValue().weight;
                    }
                }
            }
        }

        void clear() {
            synchronized (slots) {
                slots.clear();
                weight = 0;
            }
        }

        int size() {
            synchronized (slots) {
                return slots.size();
            }
        }
    }

    private final LongSupplier clock;
    private final Supplier<Duration> maxAge;
    private final Store<Key, List<TableInfo>> schemas;
    private final Store<NodeKey, List<MetaNode>> nodes;
    private final Store<MetaNode, List<IndexDef>> indexes;
    private final AtomicLong generation = new AtomicLong();

    /** Una cache con età massima e limiti predefiniti. */
    public MetadataCache() {
        this(System::nanoTime, MAX_AGE, MAX_SCHEMAS, MAX_NODES);
    }

    /**
     * Una cache con i limiti predefiniti e l'età massima scelta da chi la usa,
     * per esempio dalle preferenze dell'applicazione. Il fornitore si legge a
     * ogni richiesta: se l'età cambia, vale subito anche per ciò che è già in
     * memoria.
     *
     * @param maxAge l'età massima di adesso; zero ({@link #NEVER}) o negativa
     *     per non far scadere nulla; {@code null} vale {@link #MAX_AGE}
     */
    public MetadataCache(Supplier<Duration> maxAge) {
        this(System::nanoTime, maxAge, MAX_SCHEMAS, MAX_NODES);
    }

    /**
     * Una cache con orologio, età massima e limite degli schemi scelti, per le prove.
     *
     * @param clock l'orologio in nanosecondi, come {@link System#nanoTime()}
     * @param maxAge dopo quanto tempo una lettura si ripete; zero per mai
     * @param maxSchemas quanti schemi al massimo
     */
    public MetadataCache(LongSupplier clock, Duration maxAge, int maxSchemas) {
        this(clock, maxAge, maxSchemas, MAX_NODES);
    }

    /**
     * Una cache con orologio, età massima e limiti scelti, per le prove.
     *
     * @param clock l'orologio in nanosecondi, come {@link System#nanoTime()}
     * @param maxAge dopo quanto tempo una lettura si ripete; zero per mai
     * @param maxSchemas quanti schemi al massimo
     * @param maxNodes quanti nodi del navigator al massimo, sommando le liste
     *     (ogni lista conta uno in più dei suoi nodi)
     */
    public MetadataCache(LongSupplier clock, Duration maxAge, int maxSchemas, int maxNodes) {
        this(clock, fixed(maxAge), maxSchemas, maxNodes);
    }

    /**
     * Una cache con orologio, età massima letta a ogni richiesta e limiti
     * scelti.
     *
     * @param clock l'orologio in nanosecondi, come {@link System#nanoTime()}
     * @param maxAge l'età massima di adesso; zero ({@link #NEVER}) o negativa
     *     per non far scadere nulla; {@code null}, o un fornitore che dà
     *     {@code null}, vale {@link #MAX_AGE}
     * @param maxSchemas quanti schemi al massimo
     * @param maxNodes quanti nodi del navigator al massimo, sommando le liste
     *     (ogni lista conta uno in più dei suoi nodi)
     */
    public MetadataCache(LongSupplier clock, Supplier<Duration> maxAge, int maxSchemas, int maxNodes) {
        if (maxSchemas < 1) {
            throw new IllegalArgumentException("maxSchemas < 1");
        }
        if (maxNodes < 1) {
            throw new IllegalArgumentException("maxNodes < 1");
        }
        this.clock = Objects.requireNonNull(clock);
        this.maxAge = maxAge == null ? () -> MAX_AGE : maxAge;
        this.schemas = new Store<>(maxSchemas, tables -> 1, List::copyOf);
        this.nodes = new Store<>(maxNodes, list -> 1 + list.size(), List::copyOf);
        this.indexes = new Store<>(maxNodes, list -> 1 + list.size(), List::copyOf);
    }

    /**
     * Le tabelle di uno schema con colonne e chiavi, dalla cache o dal servizio
     * dei metadati.
     *
     * @param metadata il servizio che legge, se lo schema non c'è
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null} per i database senza schemi
     */
    public CompletableFuture<List<TableInfo>> schemaModel(MetadataService metadata, String catalog, String schema) {
        return schemaModelWithViews(metadata, catalog, schema, null).thenApply(JdbcMetadata::tablesOnly);
    }

    /**
     * Come {@link #schemaModel(MetadataService, String, String)}, con dopo le
     * tabelle anche le viste, per chi vuole tutto ciò che una query può
     * leggere. La lettura è la stessa: chi chiede le sole tabelle e chi chiede
     * anche le viste leggono il catalogo una volta.
     *
     * @param onNames riceve intanto i nomi, appena ci sono: vedi
     *     {@link #schemaModel(String, String, Function, Consumer)}
     */
    public CompletableFuture<List<TableInfo>> schemaModelWithViews(MetadataService metadata, String catalog,
            String schema, Consumer<List<MetaNode>> onNames) {
        // I nomi si chiedono sempre: chi arriva mentre la lettura è in volo può volerli.
        return schemaModel(catalog, schema, names -> metadata.schemaModelWithViews(catalog, schema, names), onNames);
    }

    /**
     * Le tabelle di uno schema, dalla cache o da {@code loader}, con i nomi in
     * anticipo. Chi arriva mentre la lettura è in volo riceve gli stessi nomi:
     * la lettura resta una.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null}
     * @param loader chi legge lo schema, chiamato solo se manca o è vecchio; gli
     *     si passa dove dare i nomi, e può non usarlo
     * @param onTables riceve i nomi, su un thread di lavoro, solo se la lettura
     *     non è già finita e il plugin li dà prima; può essere {@code null}.
     *     Può arrivare dopo il risultato: chi lo ha già deve ignorarlo
     */
    public CompletableFuture<List<TableInfo>> schemaModel(String catalog, String schema,
            Function<Consumer<List<MetaNode>>, CompletableFuture<List<TableInfo>>> loader,
            Consumer<List<MetaNode>> onTables) {
        Slot<List<TableInfo>> slot = schemas.get(new Key(catalog, schema),
                read -> loader.apply(names -> read.names.complete(List.copyOf(names))));
        if (onTables != null && !slot.future.isDone()) {
            // Fuori dal thread che legge: la lettura delle colonne non aspetta chi riceve i nomi.
            slot.names.thenAcceptAsync(onTables);
        }
        return slot.future;
    }

    /**
     * Le tabelle di uno schema, dalla cache o da {@code loader}.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null}
     * @param loader chi legge lo schema, chiamato solo se manca o è vecchio
     */
    public CompletableFuture<List<TableInfo>> schemaModel(String catalog, String schema,
            Supplier<CompletableFuture<List<TableInfo>>> loader) {
        return schemas.get(new Key(catalog, schema), slot -> loader.get()).future;
    }

    /**
     * I nodi di primo livello del navigator, sotto la connessione, dalla cache
     * o dal servizio dei metadati.
     *
     * @param metadata il servizio che legge, se la lista non c'è
     */
    public CompletableFuture<List<MetaNode>> roots(MetadataService metadata) {
        return nodes(metadata.showSystemObjects(), null, metadata::roots);
    }

    /**
     * I figli di un nodo del navigator, dalla cache o dal servizio dei metadati.
     *
     * @param metadata il servizio che legge, se la lista non c'è
     * @param parent il nodo padre
     */
    public CompletableFuture<List<MetaNode>> children(MetadataService metadata, MetaNode parent) {
        Objects.requireNonNull(parent, "parent");
        return nodes(metadata.showSystemObjects(), parent, () -> metadata.children(parent));
    }

    /**
     * I figli di un nodo del navigator, dalla cache o da {@code loader}. La
     * lista restituita non si può modificare ed è la stessa per tutti.
     *
     * @param systemObjects se la lista comprende gli oggetti di sistema: le
     *     due varianti si tengono a parte
     * @param parent il nodo padre, o {@code null} per i nodi di primo livello
     * @param loader chi legge la lista, chiamato solo se manca o è vecchia
     */
    public CompletableFuture<List<MetaNode>> nodes(boolean systemObjects, MetaNode parent,
            Supplier<CompletableFuture<List<MetaNode>>> loader) {
        return nodes.get(new NodeKey(systemObjects, parent), slot -> loader.get()).future;
    }

    /** Gli indici della tabella, dalla cache o dal servizio dei metadati. */
    public CompletableFuture<List<IndexDef>> indexes(MetadataService metadata, MetaNode table) {
        return indexes.get(table, slot -> metadata.indexes(table)).future;
    }

    /** Dimentica tutto ciò che è stato letto: la prossima richiesta rilegge. */
    public void invalidate() {
        schemas.clear();
        nodes.clear();
        indexes.clear();
        generation.incrementAndGet();
    }

    /**
     * Dimentica un nodo del navigator e ciò che gli sta sotto, per «Aggiorna»
     * su quel nodo: il resto della connessione resta in memoria. Che cosa sta
     * sotto si decide da catalogo, schema e tabella dei nodi, e nel dubbio si
     * toglie di più:
     *
     * <ul>
     *   <li>un catalogo o uno schema tolgono tutte le liste al loro interno;</li>
     *   <li>una cartella di uno schema («Tabelle», «Viste»…) toglie la sua
     *       lista e le liste di tutti gli oggetti dello stesso schema, non le
     *       altre cartelle;</li>
     *   <li>un oggetto, o una cartella sotto un oggetto, toglie la sua lista e
     *       quelle dello stesso oggetto.</li>
     * </ul>
     *
     * <p>Toglie anche il modello degli schemi che il nodo tocca, e fa crescere
     * {@link #generation()}. La lista dei nodi di primo livello resta: per
     * rileggerla c'è {@link #invalidate()}.
     *
     * @param node il nodo aggiornato; {@code null} vale {@link #invalidate()}
     */
    public void invalidate(MetaNode node) {
        if (node == null) {
            invalidate();
            return;
        }
        nodes.removeIf(key -> covers(node, key.parent()));
        indexes.removeIf(table -> covers(node, table));
        schemas.removeIf(key -> (key.catalog() == null || node.catalog() == null
                || key.catalog().equals(node.catalog()))
                && (node.kind() == MetaKind.CATALOG || Objects.equals(key.schema(), node.schema())));
        generation.incrementAndGet();
    }

    /** Vero se la lista dei figli di {@code parent} sta sotto {@code node}, o è la sua. */
    static boolean covers(MetaNode node, MetaNode parent) {
        if (parent == null) {
            return false;
        }
        if (parent.equals(node)) {
            return true;
        }
        if (!Objects.equals(node.catalog(), parent.catalog())) {
            return false;
        }
        if (node.kind() == MetaKind.CATALOG) {
            return true;
        }
        if (!Objects.equals(node.schema(), parent.schema())) {
            return false;
        }
        if (node.kind() == MetaKind.SCHEMA) {
            return true;
        }
        if (parent.kind() == MetaKind.CATALOG || parent.kind() == MetaKind.SCHEMA) {
            return false;
        }
        boolean underObject = parent.kind() != MetaKind.FOLDER || parent.table() != null;
        if (node.kind() == MetaKind.FOLDER && node.table() == null) {
            return underObject;
        }
        String object = node.table() != null ? node.table() : node.name();
        return underObject && (object.equals(parent.table()) || object.equals(parent.name()));
    }

    private static Supplier<Duration> fixed(Duration maxAge) {
        Objects.requireNonNull(maxAge, "maxAge");
        return () -> maxAge;
    }

    /** L'età massima di adesso; {@link #NEVER} se nulla scade da solo. */
    public Duration maxAge() {
        Duration d = maxAge.get();
        if (d == null) {
            return MAX_AGE;
        }
        return d.isNegative() ? NEVER : d;
    }

    /** L'età massima in nanosecondi; 0 se nulla scade. Un'età enorme satura invece di traboccare. */
    private long maxAgeNanos() {
        Duration d = maxAge();
        try {
            return d.toNanos();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    private boolean expired(long finishedAt, long now) {
        long max = maxAgeNanos();
        return max > 0 && now - finishedAt > max;
    }

    /**
     * Quando è finita una lettura, sull'orologio di questa cache: chi copia il
     * risultato tiene quest'ora accanto alla copia. Il risultato può essere in
     * memoria da un po', se lo aveva già chiesto un altro.
     *
     * @param read un future già completato dato da questa cache; per un altro
     *     vale adesso
     */
    public long readAt(CompletableFuture<?> read) {
        return read instanceof Read<?> r ? r.finishedAt : clock.getAsLong();
    }

    /** Vero se ciò che è stato letto a quell'ora, data da {@link #readAt}, è più vecchio dell'età massima. */
    public boolean expired(long readAt) {
        return expired(readAt, clock.getAsLong());
    }

    /** Cresce a ogni invalidazione: chi tiene copie proprie le butta quando cambia. */
    public long generation() {
        return generation.get();
    }

    /** Quante letture di schemi sono partite dall'inizio: serve alle prove e alle misure. */
    public int reads() {
        return schemas.reads.get();
    }

    /** Quante letture di liste di nodi sono partite dall'inizio: serve alle prove e alle misure. */
    public int nodeReads() {
        return nodes.reads.get();
    }

    /** Quanti schemi sono in memoria, letti o in volo. */
    public int size() {
        return schemas.size();
    }

    /** Quante liste di nodi sono in memoria, lette o in volo. */
    public int nodeLists() {
        return nodes.size();
    }
}
