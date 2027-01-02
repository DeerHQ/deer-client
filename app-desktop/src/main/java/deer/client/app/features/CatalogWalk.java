package deer.client.app.features;

import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/**
 * La ricerca per nome percorrendo il catalogo come il navigator: radici,
 * cataloghi e schemi, poi le cartelle di tabelle, viste e procedure. Le
 * colonne si leggono con un {@code schemaModel} per schema. Senza interfaccia
 * e senza thread: chi la chiama la esegue dove vuole.
 *
 * <p>Un annullamento ({@link SearchProvider.Sink#cancelled()}) si controlla
 * prima di ogni lettura e tra un nodo e l'altro; una lettura già partita, se
 * la sorgente aspetta con {@link #await}, smette di essere aspettata entro
 * {@link #POLL_MILLIS} millisecondi (finisce lo stesso, e resta nella cache).
 */
final class CatalogWalk {

    /** Le letture del catalogo che servono, bloccanti. */
    interface Source {
        List<MetaNode> roots() throws Exception;

        List<MetaNode> children(MetaNode parent) throws Exception;

        /** Tabelle e viste di uno schema, con le colonne. */
        List<TableInfo> schemaModel(String catalog, String schema) throws Exception;
    }

    /** Ogni quanto chi aspetta una lettura guarda se la ricerca è stata annullata. */
    static final long POLL_MILLIS = 50;

    /** Ferma il cammino: ricerca annullata o limite raggiunto. Non è un errore. */
    static final class Stop extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Stop() {
            super(null, null, false, false);
        }
    }

    private final ConnectionProfile profile;
    private final Source source;
    private final SearchQuery query;
    private final WildcardPattern pattern;
    private final SearchProvider.Sink sink;

    private CatalogWalk(ConnectionProfile profile, Source source, SearchQuery query, SearchProvider.Sink sink) {
        this.profile = profile;
        this.source = source;
        this.query = query;
        this.pattern = query.pattern();
        this.sink = sink;
    }

    /** Cerca e passa i risultati a {@code sink} finché non c'è altro, o finché il sink non dice basta. */
    static void run(ConnectionProfile profile, Source source, SearchQuery query, SearchProvider.Sink sink)
            throws Exception {
        try {
            new CatalogWalk(profile, source, query, sink).walk(source.roots());
        } catch (Stop stop) {
            // Annullata o limite raggiunto: non è un errore.
        }
    }

    /**
     * Aspetta una lettura, guardando ogni {@link #POLL_MILLIS} millisecondi se
     * la ricerca è stata annullata: in quel caso smette di aspettare con
     * {@link Stop}, che {@link #run} tratta come una fine normale. La lettura
     * non si interrompe: chi la condivide (la cache dei metadati) la riceve
     * comunque.
     *
     * @param read la lettura
     * @param cancelled vero quando la ricerca è annullata
     * @return il valore letto
     * @throws CompletionException se la lettura fallisce, con la causa
     */
    static <T> T await(CompletableFuture<T> read, BooleanSupplier cancelled) {
        while (true) {
            if (cancelled.getAsBoolean()) {
                throw new Stop();
            }
            try {
                return read.get(POLL_MILLIS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // Ancora in volo: si riguarda l'annullamento.
            } catch (ExecutionException e) {
                throw new CompletionException(e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Stop();
            }
        }
    }

    private void walk(List<MetaNode> nodes) throws Exception {
        for (MetaNode n : nodes) {
            check();
            switch (n.kind()) {
                case CATALOG, SCHEMA -> walk(children(n));
                case FOLDER -> folder(n);
                default -> {
                    // Gli oggetti fuori dalle cartelle non si cercano.
                }
            }
        }
    }

    private void folder(MetaNode folder) throws Exception {
        MetaKind of = folder.folderOf();
        if (of == null) {
            return;
        }
        boolean objects = switch (of) {
            case TABLE -> query.wants(MetaKind.TABLE);
            // Dove hanno una cartella loro, le viste materializzate si cercano con le viste.
            case VIEW, MATERIALIZED_VIEW -> query.wants(MetaKind.VIEW);
            case PROCEDURE -> query.wants(MetaKind.PROCEDURE);
            case SEQUENCE, SYNONYM, TRIGGER, PACKAGE, TYPE -> query.wants(of);
            default -> false;
        };
        if (objects) {
            for (MetaNode child : children(folder)) {
                check();
                if (query.wants(child.kind()) && pattern.matches(child.name())) {
                    emit(new SearchHit(profile, child));
                }
            }
        }
        if (of == MetaKind.TABLE && query.wants(MetaKind.COLUMN)) {
            check();
            for (TableInfo table : source.schemaModel(folder.catalog(), folder.schema())) {
                check();
                for (ColumnDef c : table.columns()) {
                    if (pattern.matches(c.name())) {
                        MetaNode t = table.table();
                        emit(new SearchHit(profile, new MetaNode(MetaKind.COLUMN, c.name(), t.catalog(), t.schema(),
                                t.name(), null, c.typeName(), true), t.kind()));
                    }
                }
            }
        }
    }

    /** I figli di un nodo, se la ricerca non è stata annullata intanto. */
    private List<MetaNode> children(MetaNode parent) throws Exception {
        check();
        return source.children(parent);
    }

    private void emit(SearchHit hit) {
        if (!sink.accept(hit)) {
            throw new Stop();
        }
    }

    private void check() {
        if (sink.cancelled()) {
            throw new Stop();
        }
    }
}
