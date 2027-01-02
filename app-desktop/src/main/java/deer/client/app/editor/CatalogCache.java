package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableOrigin;
import deer.client.engine.DatabaseSession;
import deer.client.app.shell.LocalCatalog;
import deer.client.engine.CatalogIndex;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import deer.client.sql.IdentifierCase;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.ForeignKeyRef;
import deer.client.sqltools.TableRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * I nomi del database per l'autocompletamento: schemi, tabelle, viste e colonne.
 * L'autocompletamento chiede sul thread dell'interfaccia e deve rispondere
 * subito, quindi questa cache risponde con ciò che ha e intanto carica in
 * background ciò che manca, con il servizio dei metadati (connessione e
 * thread propri). Carica solo se la connessione è già aperta: completare
 * non apre mai una connessione e non chiede password.
 *
 * <p>Gli schemi si leggono dalla {@link MetadataCache} del profilo, condivisa
 * da tutte le schede: due schede sulla stessa connessione leggono il catalogo
 * una volta. Quando quella cache si svuota (un DDL, «Aggiorna» nel navigator,
 * la connessione chiusa) questa rilegge gli schemi che conosce. Ciò che ha
 * superato l'età massima di quella cache si rilegge alla prima richiesta, e
 * intanto si risponde con ciò che c'è.
 *
 * <p>Dove il plugin li dà prima, di uno schema nuovo arrivano prima i nomi
 * delle tabelle e poi colonne, chiavi e indici: finché mancano, le
 * risposte su di loro sono «non si sa», mai «non c'è».
 */
final class CatalogCache implements CatalogView {
    /** Chiave degli oggetti di un database senza schemi, come SQLite. */
    private static final String NO_SCHEMA = "";
    private static final int MAX_PRELOADED_SCHEMAS = 8;
    /** In {@link #failed}: la lettura dell'elenco degli schemi. */
    private static final String ROOTS = "\u0000";

    /** Chi legge il catalogo, con la connessione che c'è. */
    interface Reader {
        CompletableFuture<List<MetaNode>> roots(MetadataCache cache);

        CompletableFuture<List<TableInfo>> model(MetadataCache cache, String catalog, String schema,
                Consumer<List<MetaNode>> onTables);

        default CompletableFuture<List<IndexDef>> indexes(MetadataCache cache, MetaNode table) {
            return CompletableFuture.completedFuture(List.of());
        }
    }

    /** Ciò che la cache chiede all'applicazione; le prove ne mettono uno loro. */
    interface Host {
        /** La cache condivisa del profilo, adesso. Si chiama anche da un thread di lavoro. */
        MetadataCache cache();

        /** Vuoto se la connessione non è aperta. */
        Optional<Reader> reader();

        List<VirtualKey> virtualKeys();

        /** La copia locale del catalogo, letta fuori dal thread dell'interfaccia. */
        default CompletableFuture<Optional<CatalogIndex.Snapshot>> stored() {
            return CompletableFuture.completedFuture(Optional.empty());
        }

        /** «Non verificato…» per ciò che viene dalla copia; vuoto se è già stata riletta. */
        default String staleNote(long savedAt) {
            return "";
        }

        /** Esegue sul thread dell'interfaccia, subito se ci è già. */
        void ui(Runnable r);
    }

    private final Host host;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private volatile List<String> schemas = List.of();
    private volatile boolean schemasRequested;
    private volatile CompletableFuture<Boolean> schemasPending;
    /** Le letture di schemi non ancora arrivate. */
    private final AtomicInteger reading = new AtomicInteger();
    /** Le tabelle di ogni schema, e di quali ci sono solo i nomi. */
    private final SchemaTables tables = new SchemaTables();
    private final NameIndex<List<ColumnRef>> columns = new NameIndex<>();
    private final NameIndex<List<ForeignKeyRef>> foreignKeys = new NameIndex<>();
    private final NameIndex<MetaNode> nodes = new NameIndex<>();
    /** Per tabella: le colonne che accettano NULL. */
    private final NameIndex<Set<String>> nullableColumns = new NameIndex<>();
    /** Per tabella: le prime colonne degli indici e della chiave primaria; assente se il catalogo non li dice. */
    private final NameIndex<Set<String>> indexedColumns = new NameIndex<>();
    /** Le letture di indici da segnalare all'editor quando finiscono. */
    private final Set<IndexRead> pendingIndexes = ConcurrentHashMap.newKeySet();
    /** Gli schemi la cui ultima lettura è fallita, e {@link #ROOTS}. */
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    /** Per schema, con che testo l'analisi lo ha chiesto l'ultima volta: vedi {@link #requestMissing}. */
    private final Map<String, Long> asked = new HashMap<>();
    /** Vero mentre si avvisa di una lettura fallita: chi si aggiorna allora non la fa ripartire. */
    private boolean failing;
    /** Lo schema (o il catalogo) scelto come attivo nell'editor, o null. */
    private volatile String preferred;
    /** Per schema, la lettura che dà i nomi. Si completa sul thread dell'interfaccia, anche se fallisce. */
    private final Map<String, CompletableFuture<Boolean>> loading = new ConcurrentHashMap<>();
    /** Quando è stato letto ciò che c'è, per schema e per {@link #ROOTS}; assente mentre si legge. */
    private final Map<String, Long> readAt = new ConcurrentHashMap<>();
    private final Runnable onLoaded;
    private final Runnable onFailed;
    /** La cache condivisa da cui vengono i dati, e la sua generazione quando li ha dati. */
    private volatile MetadataCache shared;
    private volatile long sharedGeneration;
    /** Cresce dopo ogni cambio di ciò che l'analisi legge: tabelle, colonne, schemi, schema preferito. */
    private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();

    /**
     * @param onLoaded chiamato quando è arrivato altro
     * @param onFailed chiamato quando una lettura fallisce: chi si aggiorna lì
     *     dentro vede ciò che c'è, senza che la lettura riparta
     */
    CatalogCache(AppContext app, ConnectionProfile profile, Runnable onLoaded, Runnable onFailed) {
        this(app, profile, null, onLoaded, onFailed);
    }

    CatalogCache(AppContext app, ConnectionProfile profile, String database, Runnable onLoaded, Runnable onFailed) {
        this(profile, app.plugins().byId(profile.driverId()).orElse(null), host(app, profile, database), onLoaded,
                onFailed);
    }

    CatalogCache(ConnectionProfile profile, DatabasePlugin plugin, Host host, Runnable onLoaded, Runnable onFailed) {
        this.profile = profile;
        this.plugin = plugin;
        this.host = host;
        this.onLoaded = onLoaded;
        this.onFailed = onFailed;
    }

    /** Gli schemi di un database diverso da quello della connessione, presi dall'elenco del server. */
    private static CompletableFuture<List<MetaNode>> schemasOf(MetadataCache cache, MetadataService md,
            String database) {
        return cache.children(md, MetadataService.DATABASES).thenCompose(all -> all.stream()
                .filter(d -> d.name().equalsIgnoreCase(database)).findFirst()
                .map(d -> cache.children(md, d)).orElseGet(() -> CompletableFuture.completedFuture(List.of())));
    }

    private static Host host(AppContext app, ConnectionProfile profile, String database) {
        return new Host() {
            @Override
            public MetadataCache cache() {
                return app.sessions().metadataCache(profile.id());
            }

            @Override
            public Optional<Reader> reader() {
                return metadata(app, profile).map(md -> new Reader() {
                    @Override
                    public CompletableFuture<List<MetaNode>> roots(MetadataCache cache) {
                        return database == null ? cache.roots(md) : schemasOf(cache, md, database);
                    }

                    @Override
                    public CompletableFuture<List<TableInfo>> model(MetadataCache cache, String catalog,
                            String schema, Consumer<List<MetaNode>> onTables) {
                        return cache.schemaModelWithViews(md, catalog, schema, onTables);
                    }

                    @Override
                    public CompletableFuture<List<IndexDef>> indexes(MetadataCache cache, MetaNode table) {
                        return cache.indexes(md, table);
                    }
                });
            }

            @Override
            public CompletableFuture<Optional<CatalogIndex.Snapshot>> stored() {
                // La copia locale è del database della connessione.
                return database == null ? LocalCatalog.of(app).snapshotLater(profile)
                        : CompletableFuture.completedFuture(Optional.empty());
            }

            @Override
            public String staleNote(long savedAt) {
                return LocalCatalog.of(app).staleNote(profile.id(), savedAt);
            }

            @Override
            public List<VirtualKey> virtualKeys() {
                return VirtualKeyStore.open(app.platform().directories().data()).keys(profile.id());
            }

            @Override
            public void ui(Runnable r) {
                Fx.later(r);
            }
        };
    }

    ConnectionProfile profile() {
        return profile;
    }

    private boolean storedAsked;
    /** Schemi letti dal database: la copia locale non li tocca più. */
    private final Set<String> live = ConcurrentHashMap.newKeySet();
    /** Schemi che vengono solo dalla copia: l'analisi non se ne fida. */
    private final Set<String> unverified = ConcurrentHashMap.newKeySet();
    private volatile long storedAt;

    /** Mette subito a disposizione del completamento ciò che c'era, anche a connessione chiusa. */
    private void showStored() {
        if (storedAsked || plugin == null) {
            return;
        }
        storedAsked = true;
        // Async: una copia già pronta si elaborerebbe qui, e index() legge da disco le chiavi virtuali.
        host.stored().thenAcceptAsync(found -> found.ifPresent(snapshot -> {
            storedAt = snapshot.savedAt();
            List<String> names = new ArrayList<>();
            Map<String, List<TableRef>> ready = new java.util.LinkedHashMap<>();
            for (CatalogIndex.Schema s : snapshot.schemas()) {
                if (s.schema() != null) {
                    names.add(s.schema());
                }
                boolean byCatalog = plugin.usesCatalogs() && s.schema() == null && s.catalog() != null;
                String key = byCatalog ? s.catalog() : s.schema() == null ? NO_SCHEMA : s.schema();
                synchronized (live) {
                    if (!live.contains(key)) {
                        unverified.add(key);
                        ready.put(key, index(key, byCatalog, s.tables()));
                    }
                }
            }
            host.ui(() -> {
                if (schemas.isEmpty()) {
                    schemas = List.copyOf(names);
                }
                ready.forEach((key, refs) -> {
                    if (!live.contains(key)) {
                        tables.publish(key, refs);
                    }
                });
                revision.incrementAndGet();
                onLoaded.run();
            });
        }));
    }

    /** Comincia a caricare gli schemi e le tabelle dello schema predefinito, se la connessione è aperta. */
    void prime() {
        if (failing) {
            return;
        }
        showStored();
        checkFresh();
        if (schemasRequested && !expired(ROOTS) || plugin == null) {
            return;
        }
        host.reader().ifPresent(md -> {
            schemasRequested = true;
            Long before = readAt.remove(ROOTS);
            // Le note pronte per il primo completamento, che non aspetta il disco.
            deer.client.app.notes.ObjectNotes.refresh(profile.id());
            if (!plugin.usesSchemas()) {
                load(md, NO_SCHEMA);
                return;
            }
            CompletableFuture<Boolean> read = new CompletableFuture<>();
            schemasPending = read;
            MetadataCache cache = host.cache();
            long generation = cache.generation();
            CompletableFuture<List<MetaNode>> roots = md.roots(cache);
            roots.whenComplete((nodes, e) -> host.ui(() -> {
                if (stale(cache, generation)) {
                    read.complete(false);
                    discard();
                    return;
                }
                if (e != null) {
                    schemasPending = null;
                    // L'elenco di prima resta, ancora scaduto: la prossima richiesta riprova.
                    schemasRequested = before != null;
                    keepOld(ROOTS, before);
                    failed.add(ROOTS);
                    revision.incrementAndGet();
                    read.complete(false);
                    notifyFailure();
                    return;
                }
                failed.remove(ROOTS);
                readAt.put(ROOTS, cache.readAt(roots));
                List<String> names = new ArrayList<>();
                for (MetaNode n : nodes) {
                    if (n.kind() == MetaKind.SCHEMA) {
                        names.add(n.name());
                    }
                }
                schemas = List.copyOf(names);
                // Uno schema che non c'è più sparisce con i suoi oggetti.
                for (String gone : unverified) {
                    if (!names.contains(gone) && !catalogMode()) {
                        tables.publish(gone, List.of());
                    }
                }
                String preferred = defaultSchema();
                if (preferred != null) {
                    load(md, preferred);
                }
                names.stream().filter(n -> !n.equals(preferred)).limit(MAX_PRELOADED_SCHEMAS)
                        .forEach(n -> load(md, n));
                // Dopo le richieste: per l'analisi non c'è un momento in cui nulla è in lettura.
                schemasPending = null;
                revision.incrementAndGet();
                read.complete(true);
                onLoaded.run();
            }));
        });
    }

    @Override
    public List<String> schemas() {
        prime();
        return schemas;
    }

    @Override
    public List<TableRef> tables(String schemaOrNull) {
        prime();
        String key = schemaOrNull == null ? defaultKey() : resolveSchema(schemaOrNull);
        if (key == null) {
            return List.of();
        }
        List<TableRef> cached = tables.get(key);
        // Con i soli nomi si richiede: se la lettura del resto è fallita, si riprova.
        if (incomplete(key)) {
            host.reader().ifPresent(md -> load(md, key));
            // Un'altra scheda può aver già i nomi in volo: arrivano dentro load.
            cached = tables.get(key);
        }
        return cached == null ? List.of() : cached;
    }

    @Override
    public List<ColumnRef> columns(TableRef table) {
        return lookup(columns, table).orElse(List.of());
    }

    /** La nota scritta nel progetto sulla tabella o sulla colonna, se è già in memoria. */
    @Override
    public String note(TableRef table, String columnOrNull) {
        String stale = unverified(table.schema()) ? host.staleNote(storedAt) : "";
        String note = deer.client.app.notes.ObjectNotes.peek(profile.id(), columnOrNull == null
                ? deer.client.app.notes.NoteKey.table(table.schema(), table.name())
                : deer.client.app.notes.NoteKey.column(table.schema(), table.name(), columnOrNull)).orElse("");
        return stale.isEmpty() ? note : note.isEmpty() ? stale : stale + "\n\n" + note;
    }

    private boolean unverified(String schemaOrNull) {
        if (unverified.isEmpty()) {
            return false;
        }
        String key = schemaOrNull == null ? defaultKey() : resolveSchema(schemaOrNull);
        return key != null && unverified.contains(key);
    }

    @Override
    public List<ForeignKeyRef> foreignKeys(TableRef table) {
        return lookup(foreignKeys, table).orElse(List.of());
    }

    @Override
    public boolean namesDifferByCase() {
        return plugin != null && plugin.namesDifferByCase();
    }

    @Override
    public Optional<List<TableRef>> loadedTables(String schemaOrNull) {
        String key = schemaOrNull == null ? defaultKey() : resolveSchema(schemaOrNull);
        // I controlli prima dell'esecuzione non si basano sulla copia.
        return key == null || unverified.contains(key) ? Optional.empty() : Optional.ofNullable(tables.get(key));
    }

    /** Vero se si sta ancora leggendo: ciò che il catalogo risponde adesso può crescere da sé. */
    boolean pending() {
        return schemasPending != null || reading.get() > 0;
    }

    /**
     * Vero mentre si leggono per la prima volta gli schemi o le tabelle dello
     * schema predefinito. Dopo una lettura fallita è falso: non si aspetta
     * ciò che può non arrivare.
     */
    boolean awaitingTables() {
        if (schemasPending != null) {
            return true;
        }
        String key = defaultKey();
        return key != null && loading.containsKey(key) && !failed.contains(key) && tables.get(key) == null;
    }

    @Override
    public long revision() {
        return revision.get();
    }

    @Override
    public List<String> loadedSchemas() {
        return tables.schemas().stream().filter(s -> !unverified.contains(s)).toList();
    }

    @Override
    public Optional<List<ColumnRef>> loadedColumns(TableRef table) {
        return unverified(table.schema()) ? Optional.empty() : lookup(columns, table);
    }

    @Override
    public Optional<Boolean> nullable(TableRef table, String column) {
        if (unverified(table.schema())) {
            return Optional.empty();
        }
        return lookup(nullableColumns, table).map(set -> set.contains(column));
    }

    @Override
    public Optional<Boolean> indexed(TableRef table, String column) {
        if (unverified(table.schema())) {
            return Optional.empty();
        }
        if (lookup(indexedColumns, table).filter(set -> set.contains(column)).isPresent()) {
            return Optional.of(true);
        }
        return node(table).filter(t -> t.kind() == MetaKind.TABLE || t.kind() == MetaKind.MATERIALIZED_VIEW)
                .flatMap(t -> host.reader().flatMap(reader -> indexed(reader, t, column)));
    }

    private record IndexRead(CompletableFuture<List<IndexDef>> future, long generation) {}

    /** Gli indici si chiedono solo per le tabelle che servono al linter, senza aspettarne la lettura. */
    private Optional<Boolean> indexed(Reader reader, MetaNode table, String column) {
        MetadataCache cache = host.cache();
        long generation = cache.generation();
        var read = reader.indexes(cache, table);
        if (!read.isDone()) {
            IndexRead waiting = new IndexRead(read, generation);
            if (pendingIndexes.add(waiting)) {
                read.whenComplete((indexes, error) -> host.ui(() -> {
                    pendingIndexes.remove(waiting);
                    if (error == null && !stale(cache, generation)) {
                        revision.incrementAndGet();
                        onLoaded.run();
                    }
                }));
            }
            return Optional.empty();
        }
        if (read.isCompletedExceptionally() || stale(cache, generation)) {
            return Optional.empty();
        }
        return Optional.of(read.getNow(List.of()).stream().anyMatch(i -> !i.columns().isEmpty()
                && i.columns().getFirst().equalsIgnoreCase(column)));
    }

    /** Vero se dello schema ci sono i nomi delle tabelle, ma non ancora colonne e chiavi. */
    boolean namesOnly(String schemaOrNull) {
        String key = schemaOrNull == null ? defaultKey() : resolveSchema(schemaOrNull);
        return key != null && tables.namesOnly(key);
    }

    /**
     * Vero se una tabella nominata senza schema può ancora comparire: si sta
     * leggendo, oppure dello schema predefinito ci sono solo i nomi e altri
     * schemi non sono letti.
     */
    @Override
    public boolean tablesIncomplete() {
        if (pending()) {
            return true;
        }
        String key = defaultKey();
        return key != null && tables.namesOnly(key) && schemas.stream().anyMatch(s -> tables.get(s) == null);
    }

    /** Vero se dello schema manca qualcosa, o se ciò che c'è è scaduto: chi lo chiede lo fa leggere. */
    private boolean incomplete(String key) {
        return tables.get(key) == null || tables.namesOnly(key) || expired(key);
    }

    private boolean expired(String key) {
        Long at = readAt.get(key);
        return at != null && host.cache().expired(at);
    }

    /** Dopo una lettura fallita ciò che c'era resta com'era, con la sua ora. */
    private void keepOld(String key, Long before) {
        if (before != null) {
            readAt.putIfAbsent(key, before);
        }
    }

    /**
     * Ciò che l'analisi semantica vuole e non c'è intero: lo schema predefinito
     * e quelli che il testo nomina, se mancano, hanno solo i nomi o sono scaduti. Le
     * richieste in volo non si raddoppiano. Una lettura fallita si ripete al
     * più una volta per testo: l'analisi rifatta per quel fallimento non la
     * riavvia all'infinito.
     *
     * @param named gli schemi nominati nel testo
     * @param text un numero che cambia quando cambia il testo
     */
    void requestMissing(Collection<String> named, long text) {
        if (failed.contains(ROOTS) && !firstFor(ROOTS, text)) {
            return;
        }
        request(null, text);
        named.forEach(s -> request(s, text));
    }

    private void request(String schemaOrNull, long text) {
        String key = schemaOrNull == null ? defaultKey() : resolveSchema(schemaOrNull);
        if (key != null && (!incomplete(key) || !firstFor(key, text) && failed.contains(key))) {
            return;
        }
        tables(schemaOrNull);
    }

    /** Segna la richiesta; vero se con questo testo è la prima. */
    private boolean firstFor(String key, long text) {
        Long before = asked.put(key, text);
        return before == null || before != text;
    }

    /** Il nodo del navigator di una tabella o vista già caricata, per aprirne l'editor. */
    Optional<MetaNode> node(TableRef table) {
        return lookup(nodes, table);
    }

    /**
     * La tabella o vista con questo nome, senza distinguere le maiuscole se
     * non c'è quella scritta uguale.
     *
     * @param schemaOrNull lo schema scritto davanti al nome, o null
     */
    Optional<TableRef> find(String schemaOrNull, String name) {
        TableRef match = null;
        for (TableRef t : tables(schemaOrNull)) {
            if (t.name().equals(name)) {
                return Optional.of(t);
            }
            if (match == null && t.name().equalsIgnoreCase(name)) {
                match = t;
            }
        }
        return Optional.ofNullable(match);
    }

    /**
     * La tabella che una lettura ha letto, da modificare: il nome si risolve come lo legge il server
     * ({@code names}), non per somiglianza. Vuoto se più tabelle o schemi possono essere quello.
     * Se il catalogo non è ancora caricato, il nodo si fa dal nome, quando è certo com'è scritto
     * nel database.
     */
    Optional<MetaNode> table(TableOrigin origin, IdentifierCase names) {
        return lookupTable(origin, names).node();
    }

    /**
     * Come {@link #table}, aspettando i nomi che servono al risultato della query. Se nel frattempo
     * la griglia mostra altro non si chiedono i metadati per le righe di prima.
     */
    void whenTable(TableOrigin origin, IdentifierCase names, BooleanSupplier current,
            Consumer<Optional<MetaNode>> done) {
        if (!current.getAsBoolean()) {
            return;
        }
        TableLookup found = lookupTable(origin, names);
        if (found.reading() == null) {
            done.accept(found.node());
            return;
        }
        found.reading().thenAccept(loaded -> {
            if (loaded) {
                whenTable(origin, names, current, done);
            } else if (current.getAsBoolean()) {
                done.accept(Optional.empty());
            }
        });
    }

    /** Se il nome non è ancora certo, solo la lettura che può risolverlo, oppure nessuna. */
    private record TableLookup(Optional<MetaNode> node, CompletableFuture<Boolean> reading) {}

    private TableLookup lookupTable(TableOrigin origin, IdentifierCase names) {
        prime();
        String schema = null;
        if (origin.schema() != null) {
            schema = pick(origin.schema(), origin.schemaQuoted(), schemas, names).orElse(null);
            if (schema == null) {
                return new TableLookup(Optional.empty(), schemasPending);
            }
        }
        String wanted = schema != null ? schema : catalogMode() && origin.catalog() != null ? origin.catalog() : null;
        String key = wanted != null ? wanted : defaultKey();
        if (key == null) {
            return new TableLookup(Optional.empty(), schemasPending);
        }
        if (incomplete(key)) {
            host.reader().ifPresent(md -> load(md, key));
        }
        List<TableRef> known = tables.get(key);
        List<String> loaded = known == null ? List.of() : known.stream().map(TableRef::name).toList();
        Optional<String> name = pick(origin.table(), origin.tableQuoted(), loaded, names);
        if (name.isEmpty()) {
            return new TableLookup(Optional.empty(), known == null ? loading.get(key) : null);
        }
        MetaNode node = loaded.contains(name.get()) ? nodes.get(key(key, name.get())).orElse(null) : null;
        return new TableLookup(Optional.of(located(node, origin, schema, name.get(),
                plugin != null && plugin.usesSchemas())), null);
    }

    /** Come {@link #table}, senza un catalogo caricato da guardare. */
    static Optional<MetaNode> unloaded(TableOrigin origin, IdentifierCase names, boolean usesSchemas) {
        String schema = origin.schema() == null ? null
                : names.stored(origin.schema(), origin.schemaQuoted()).orElse(null);
        if (origin.schema() != null && schema == null) {
            return Optional.empty();
        }
        return names.stored(origin.table(), origin.tableQuoted())
                .map(name -> located(null, origin, schema, name, usesSchemas));
    }

    private static Optional<String> pick(String written, boolean quoted, List<String> known, IdentifierCase names) {
        Optional<String> found = names.resolve(written, quoted, known);
        // Se un nome simile c'è ma non si sa se è quello, non si indovina.
        if (found.isEmpty() && (names == IdentifierCase.PRESERVED || names == IdentifierCase.UNKNOWN)
                && known.stream().anyMatch(written::equalsIgnoreCase)) {
            return Optional.empty();
        }
        return found.or(() -> names.stored(written, quoted));
    }

    /** Il nodo con il catalogo e lo schema che la sessione ha letto. */
    private static MetaNode located(MetaNode node, TableOrigin origin, String schema, String name,
            boolean usesSchemas) {
        MetaKind kind = node == null ? MetaKind.TABLE : node.kind();
        String catalog = origin.catalog() != null ? origin.catalog() : node == null ? null : node.catalog();
        return new MetaNode(kind, name, catalog, usesSchemas || origin.catalog() == null ? schema : null, null, null,
                node == null ? "" : node.detail(), false);
    }

    /**
     * Rende {@code schema} quello predefinito per i nomi senza schema, come
     * l'ha scelto l'utente nell'editor; {@code null} torna alla scelta automatica.
     */
    void setPreferredSchema(String schema) {
        preferred = schema;
        revision.incrementAndGet();
        // Prima di leggere: una lettura deve sapere di quale cache è.
        checkFresh();
        host.reader().ifPresent(md -> {
            String key = defaultKey();
            if (key != null) {
                load(md, key);
            }
        });
    }

    /**
     * Gli schemi tra cui scegliere quello attivo: gli schemi del database o, per
     * i motori che partono dai cataloghi, i cataloghi. Vuoto se la connessione
     * non è aperta o il motore non ne ha.
     */
    CompletableFuture<List<String>> schemaChoices() {
        Optional<Reader> md = plugin == null ? Optional.empty() : host.reader();
        if (md.isEmpty() || (!plugin.usesSchemas() && !plugin.usesCatalogs())) {
            return CompletableFuture.completedFuture(List.of());
        }
        return md.get().roots(host.cache()).thenApply(nodes -> {
            List<String> schemaNames = new ArrayList<>();
            List<String> catalogNames = new ArrayList<>();
            for (MetaNode n : nodes) {
                if (n.kind() == MetaKind.SCHEMA && !plugin.isSystemSchema(n.name())) {
                    schemaNames.add(n.name());
                } else if (n.kind() == MetaKind.CATALOG && !plugin.isSystemSchema(n.name())) {
                    catalogNames.add(n.name());
                }
            }
            return List.copyOf(schemaNames.isEmpty() ? catalogNames : schemaNames);
        });
    }

    private <T> Optional<T> lookup(NameIndex<T> index, TableRef table) {
        String schema = table.schema() == null ? defaultKey() : resolveSchema(table.schema());
        return index.get(key(schema, table.name()));
    }

    /** Vero se gli oggetti si cercano per catalogo e non per schema, come in MySQL. */
    private boolean catalogMode() {
        return plugin != null && plugin.usesCatalogs() && (!plugin.usesSchemas() || schemas.isEmpty());
    }

    /** Dove stanno gli oggetti nominati senza nome davanti; {@code database} è quello della scheda, o null. */
    RoutineCatalog.Place place(String database) {
        String key = defaultKey();
        if (key == null || key.equals(NO_SCHEMA)) {
            return new RoutineCatalog.Place(database, null);
        }
        return catalogMode() ? new RoutineCatalog.Place(key, null) : new RoutineCatalog.Place(database, key);
    }

    /** La chiave degli oggetti nominati senza schema. */
    private String defaultKey() {
        if (catalogMode() || plugin == null || !plugin.usesSchemas()) {
            String p = preferred;
            return p == null ? NO_SCHEMA : p;
        }
        return defaultSchema();
    }

    private String resolveSchema(String name) {
        String found = schemaNamed(schemas, name);
        return found == null ? name : found;
    }

    /** Lo schema scritto uguale, altrimenti uno che differisce solo per le maiuscole, o null. */
    private static String schemaNamed(List<String> all, String name) {
        if (all.contains(name)) {
            return name;
        }
        for (String s : all) {
            if (s.equalsIgnoreCase(name)) {
                return s;
            }
        }
        return null;
    }

    /** Lo schema degli oggetti nominati senza schema: quello attivo, public, quello dell'utente, o il primo. */
    private String defaultSchema() {
        List<String> all = schemas;
        String p = preferred;
        if (p != null) {
            String found = schemaNamed(all, p);
            if (found != null) {
                return found;
            }
        }
        for (String candidate : List.of("public", profile.user(), "main", "dbo")) {
            String found = candidate.isEmpty() ? null : schemaNamed(all, candidate);
            if (found != null) {
                return found;
            }
        }
        return all.isEmpty() ? null : all.getFirst();
    }

    /**
     * Se la cache condivisa è stata svuotata, o è un'altra, quello che c'è qui
     * è vecchio: si rileggono gli schemi già caricati e quelli in lettura, che
     * non sono ancora tra i caricati. I dati vecchi restano finché arrivano i
     * nuovi, così il completamento non resta vuoto.
     */
    private void checkFresh() {
        MetadataCache current = host.cache();
        if (failing || current == shared && current.generation() == sharedGeneration) {
            return;
        }
        boolean first = shared == null;
        shared = current;
        sharedGeneration = current.generation();
        if (first) {
            return;
        }
        Set<String> wanted = new LinkedHashSet<>();
        // Lo schema predefinito per primo: le letture vanno in fila, ed è quello che si aspetta.
        String main = defaultKey();
        if (main != null && (loading.containsKey(main) || tables.get(main) != null)) {
            wanted.add(main);
        }
        wanted.addAll(loading.keySet());
        wanted.addAll(tables.schemas());
        loading.clear();
        failed.clear();
        // Anche l'elenco degli schemi in volo è superato: quando arriva non conta.
        schemasRequested = false;
        schemasPending = null;
        host.reader().ifPresent(md -> wanted.forEach(s -> load(md, s)));
    }

    private void load(Reader md, String schema) {
        CompletableFuture<Boolean> read = new CompletableFuture<>();
        if (failing) {
            return;
        }
        if (expired(schema)) {
            // La lettura di prima è finita: quella nuova può partire.
            loading.remove(schema);
        }
        if (loading.putIfAbsent(schema, read) != null) {
            return;
        }
        Long before = readAt.remove(schema);
        boolean byCatalog = catalogMode() && !schema.isEmpty();
        MetadataCache cache = host.cache();
        long generation = cache.generation();
        reading.incrementAndGet();
        // Con migliaia di tabelle questo giro costa decine di millisecondi e legge un file:
        // si fa fuori dal thread dell'interfaccia, che riceve solo la lista finita.
        CompletableFuture<List<TableInfo>> model = md.model(cache, byCatalog ? schema : null,
                byCatalog || schema.isEmpty() ? null : schema,
                names -> publishNames(cache, generation, schema, byCatalog, names, read));
        // Una lettura superata non tocca le mappe di colonne e chiavi.
        model.thenApplyAsync(infos -> {
            if (stale(cache, generation)) {
                return null;
            }
            synchronized (live) {
                live.add(schema);
                return index(schema, byCatalog, infos);
            }
        })
                .whenComplete((refs, e) -> host.ui(() -> {
                    reading.decrementAndGet();
                    if (stale(cache, generation)) {
                        read.complete(false);
                        discard();
                    } else if (e != null) {
                        failed.add(schema);
                        loading.remove(schema, read);
                        keepOld(schema, before);
                        // Una parte delle colonne può essere già cambiata.
                        revision.incrementAndGet();
                        read.complete(false);
                        notifyFailure();
                    } else {
                        failed.remove(schema);
                        readAt.put(schema, cache.readAt(model));
                        tables.publish(schema, refs);
                        unverified.remove(schema);
                        // La revisione cambia dopo le mappe e dopo il conto delle letture.
                        revision.incrementAndGet();
                        read.complete(true);
                        onLoaded.run();
                    }
                }));
    }

    /** Vero se la cache condivisa è stata svuotata o cambiata da quando la lettura è partita. */
    private boolean stale(MetadataCache cache, long generation) {
        return cache.generation() != generation || cache != host.cache();
    }

    /**
     * Una lettura superata: ciò che ha dato non si tiene. Se nessuno lo ha già
     * fatto, riparte il caricamento, di tutto ciò che c'era o era in lettura.
     * Si avvisa anche quando la rilettura è già finita: solo adesso non c'è più
     * nulla in volo.
     */
    private void discard() {
        revision.incrementAndGet();
        prime();
        onLoaded.run();
    }

    private void notifyFailure() {
        failing = true;
        try {
            onFailed.run();
        } finally {
            failing = false;
        }
    }

    /**
     * I nomi prima di colonne e chiavi, solo se dello schema non ci sono già
     * i dati interi: dopo un DDL quelli vecchi restano finché arrivano i
     * nuovi. Si chiama da un thread di lavoro, che prepara le liste; al thread
     * dell'interfaccia restano il controllo e la pubblicazione. Le mappe di
     * colonne, chiavi e indici restano senza voce, che vuol dire «non si sa» e
     * non «non c'è».
     */
    private void publishNames(MetadataCache cache, long generation, String schema, boolean byCatalog,
            List<MetaNode> names, CompletableFuture<Boolean> read) {
        List<TableRef> refs = new ArrayList<>(names.size());
        Map<String, MetaNode> found = new HashMap<>();
        for (MetaNode t : names) {
            refs.add(ref(schema, byCatalog, t));
            found.put(key(schema, t.name()), t);
        }
        List<TableRef> ready = List.copyOf(refs);
        host.ui(() -> {
            if (stale(cache, generation) || !tables.publishNames(schema, ready)) {
                return;
            }
            found.forEach(nodes::put);
            revision.incrementAndGet();
            read.complete(true);
            onLoaded.run();
        });
    }

    private static TableRef ref(String schema, boolean byCatalog, MetaNode t) {
        boolean view = t.kind() == MetaKind.VIEW || t.kind() == MetaKind.MATERIALIZED_VIEW;
        return new TableRef(schema.isEmpty() || byCatalog ? null : schema, t.name(),
                view ? TableRef.Kind.VIEW : TableRef.Kind.TABLE);
    }

    /** Riempie le mappe delle colonne, delle chiavi e degli indici; dà le tabelle dello schema. */
    private List<TableRef> index(String schema, boolean byCatalog, List<TableInfo> infos) {
        List<TableRef> refs = new ArrayList<>();
        Set<String> present = new java.util.HashSet<>();
        // Le chiavi esterne virtuali valgono come le vere per completare i JOIN.
        List<VirtualKey> virtual = host.virtualKeys();
        boolean caseSensitive = namesDifferByCase();
        for (TableInfo catalogInfo : infos) {
            TableInfo info = VirtualKeyStore.withVirtualKeys(catalogInfo, virtual, caseSensitive);
            MetaNode t = info.table();
            refs.add(ref(schema, byCatalog, t));
            present.add(key(schema, t.name()));
            nodes.put(key(schema, t.name()), t);
            List<ForeignKeyRef> fks = new ArrayList<>();
            for (ForeignKeyDef fk : info.foreignKeys()) {
                if (fk.columns().size() == fk.refColumns().size()) {
                    fks.add(new ForeignKeyRef(fk.columns(), fk.refSchema(), fk.refTable(), fk.refColumns()));
                }
            }
            foreignKeys.put(key(schema, t.name()), List.copyOf(fks));
            if (info.columns().isEmpty()) {
                // Una vista che il motore non sa più leggere: le colonne non si sanno, e non «non ce ne sono».
                columns.remove(key(schema, t.name()));
                nullableColumns.remove(key(schema, t.name()));
                indexedColumns.remove(key(schema, t.name()));
                continue;
            }
            List<ColumnRef> cols = new ArrayList<>();
            for (ColumnDef c : info.columns()) {
                cols.add(new ColumnRef(c.name(), c.typeName().toLowerCase(Locale.ROOT)));
            }
            columns.put(key(schema, t.name()), List.copyOf(cols));
            Set<String> nullable = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (ColumnDef c : info.columns()) {
                if (c.nullable()) {
                    nullable.add(c.name());
                }
            }
            nullableColumns.put(key(schema, t.name()), nullable);
            if (!info.indexes().isEmpty() || !info.primaryKey().isEmpty()) {
                Set<String> indexed = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                if (!info.primaryKey().isEmpty()) {
                    indexed.add(info.primaryKey().getFirst());
                }
                for (IndexDef index : info.indexes()) {
                    if (!index.columns().isEmpty()) {
                        indexed.add(index.columns().getFirst());
                    }
                }
                indexedColumns.put(key(schema, t.name()), indexed);
            } else {
                indexedColumns.remove(key(schema, t.name()));
            }
        }
        // Di una tabella eliminata non resta niente da proporre.
        for (NameIndex<?> known : List.of(nodes, columns, foreignKeys, nullableColumns, indexedColumns)) {
            known.keepOnly(key(schema, ""), present);
        }
        return List.copyOf(refs);
    }

    private static String key(String schema, String table) {
        return (schema == null ? "" : schema) + "\u0000" + table;
    }

    private static Optional<MetadataService> metadata(AppContext app, ConnectionProfile profile) {
        // La connessione condivisa, o quella di un editor quando ogni editor ha la sua.
        Optional<DatabaseSession> session = app.sessions().session(profile.id()).or(() -> app.sessions().all()
                .stream().filter(s -> s.profile().id().equals(profile.id())).findFirst());
        if (session.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(session.get().metadata());
        } catch (DatabaseException e) {
            return Optional.empty();
        }
    }
}
