package deer.client.app.features;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectState;
import deer.client.engine.MetadataService;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.ScriptFolder;
import deer.client.sqltools.SourceMatcher;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * La ricerca di un testo nei sorgenti del database e negli script di una
 * cartella. Blocca chi la chiama: va eseguita fuori dal thread JavaFX. I
 * sorgenti restano in memoria, mai sul disco.
 */
final class SourceSearch {

    /** Lo stato che un oggetto deve avere. */
    enum Status { ALL, VALID, INVALID }

    /** Quali oggetti del database guardare. */
    record Filter(String schema, Set<MetaKind> kinds, Status status, LocalDate modifiedSince,
            List<String> databases, String word) {}

    /** Le parole delle intestazioni, che il client può aggiungere al codice del server. */
    private static final String HEADER = "create or replace force editionable noneditionable alter view "
            + "procedure function trigger package type body";

    /**
     * Il testo cercato, se si può far fare al server il primo filtro: una parola sola che non sta nelle
     * intestazioni. Altrimenti {@code null}.
     */
    static String serverWord(String text, boolean regex) {
        return !regex && text.matches("[\\p{L}\\p{N}_$#]{3,}") && !HEADER.contains(text.toLowerCase(Locale.ROOT))
                ? text : null;
    }

    /**
     * Un risultato: un oggetto del database ({@code node}) o un file
     * ({@code file}), con la riga e il sorgente in cui si trova.
     */
    record Row(ConnectionProfile profile, MetaNode node, Path file, SourceMatcher.Match match, String source) {
        String name() {
            return node != null ? node.name() : String.valueOf(file.getFileName());
        }

        /** Lo schema (o catalogo) dell'oggetto, o la cartella del file. */
        String container() {
            if (node == null) {
                return String.valueOf(file.getParent());
            }
            return SourceSearch.container(node);
        }
    }

    /** Chi riceve ciò che la ricerca trova. */
    interface Listener {
        void progress(int done, int total);

        void hits(List<Row> rows);

        /** Un oggetto o un file che non si è potuto controllare. */
        void unchecked(String name);

        /** Un filtro di stato o data che per qualche oggetto non si è potuto applicare. */
        void unknownState();
    }

    private final SourceMatcher matcher;
    private final BooleanSupplier cancelled;
    private final Listener listener;

    SourceSearch(SourceMatcher matcher, BooleanSupplier cancelled, Listener listener) {
        this.matcher = matcher;
        this.cancelled = cancelled;
        this.listener = listener;
    }

    static String container(MetaNode n) {
        String container = n.schema() != null ? n.schema() : n.catalog();
        return container == null ? "" : container;
    }

    void database(ConnectionProfile profile, MetadataService metadata, SqlFlavor flavor, Filter filter) {
        String schema = filter.schema().strip();
        // Senza scelta si guarda il database della connessione.
        List<String> databases = filter.databases().isEmpty()
                ? java.util.Collections.singletonList(null) : filter.databases();
        List<MetaNode> objects = new ArrayList<>();
        Set<String> without = new java.util.HashSet<>();
        for (String database : databases) {
            CatalogWalk.await(database == null ? metadata.sourceObjects(filter.kinds())
                    : metadata.sourceObjects(database, filter.kinds()), cancelled).stream()
                    .filter(n -> schema.isEmpty() || container(n).equalsIgnoreCase(schema))
                    .forEach(objects::add);
            if (filter.word() != null) {
                try {
                    CatalogWalk.await(metadata.sourcesWithout(database, filter.word()), cancelled)
                            .forEach(key -> without.add(database + "|" + key));
                } catch (java.util.concurrent.CompletionException e) {
                    // Senza il filtro del server si leggono tutti.
                }
            }
        }
        Map<String, Map<String, ObjectState>> states = new HashMap<>();
        int done = 0;
        for (MetaNode node : objects) {
            if (cancelled.getAsBoolean()) {
                return;
            }
            listener.progress(++done, objects.size());
            String database = filter.databases().isEmpty() ? null : node.catalog();
            if (excluded(node, database, filter.word(), without)) {
                continue;
            }
            String name = node.kind().name() + " " + node.distinctName();
            try {
                if (filter.status() != Status.ALL || filter.modifiedSince() != null) {
                    String container = container(node);
                    ObjectState state = states.computeIfAbsent(database + "|" + container,
                            c -> CatalogWalk.await(database == null ? metadata.objectStates(container)
                                    : metadata.objectStates(database, container), cancelled))
                            .get(ObjectState.key(container, node.name()));
                    if (!matches(state, filter)) {
                        continue;
                    }
                }
                var source = CatalogWalk.await(metadata.readableSource(node), cancelled);
                if (source.isEmpty()) {
                    listener.unchecked(name);
                    continue;
                }
                String text = source.get().replace("\r\n", "\n").replace('\r', '\n');
                emit(matcher.find(text, flavor, cancelled).stream()
                        .map(m -> new Row(profile, node, null, m, text)).toList());
            } catch (java.util.concurrent.CompletionException e) {
                // Un oggetto illeggibile non ferma la ricerca: si dice quale è.
                listener.unchecked(name);
            }
        }
    }

    private static boolean excluded(MetaNode node, String database, String word, Set<String> without) {
        if (word == null || without.isEmpty()) {
            return false;
        }
        String schema = container(node);
        // Il nome compare nell'intestazione, anche quando il codice del server non lo contiene.
        return !(schema + "." + node.name()).toLowerCase(Locale.ROOT).contains(word.toLowerCase(Locale.ROOT))
                && without.contains(database + "|" + DatabasePlugin.sourceKey(node.kind(), schema, node.name()));
    }

    private boolean matches(ObjectState state, Filter filter) {
        if (state == null) {
            listener.unknownState();
            return true;
        }
        if (filter.status() != Status.ALL && state.invalid() != (filter.status() == Status.INVALID)) {
            return false;
        }
        if (filter.modifiedSince() == null) {
            return true;
        }
        if (state.modified() == null) {
            listener.unknownState();
            return true;
        }
        return !state.modified().toLocalDate().isBefore(filter.modifiedSince());
    }

    void folder(Path folder, SqlFlavor flavor) throws IOException {
        ScriptFolder.Listing listing = ScriptFolder.list(folder, cancelled);
        listing.unread().forEach(p -> listener.unchecked(p.toString()));
        int done = 0;
        for (Path file : listing.scripts()) {
            if (cancelled.getAsBoolean()) {
                return;
            }
            listener.progress(++done, listing.scripts().size());
            try {
                String text = ScriptFolder.read(file).replace("\r\n", "\n").replace('\r', '\n');
                emit(matcher.find(text, flavor, cancelled).stream()
                        .map(m -> new Row(null, null, file, m, text)).toList());
            } catch (IOException e) {
                listener.unchecked(file.toString());
            }
        }
    }

    private void emit(List<Row> rows) {
        if (!rows.isEmpty()) {
            listener.hits(new ArrayList<>(rows));
        }
    }

    /** I risultati come CSV: le stesse righe della tabella. */
    static String csv(List<String> header, List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        line(out, header);
        rows.forEach(r -> line(out, r));
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            String cell = cells.get(i) == null ? "" : cells.get(i);
            // Il testo del server non deve diventare una formula in un foglio di calcolo.
            if (!cell.isEmpty() && "=@+".indexOf(cell.charAt(0)) >= 0) {
                cell = "'" + cell;
            }
            out.append(i > 0 ? "," : "").append('"').append(cell.replace("\"", "\"\"")).append('"');
        }
        out.append("\r\n");
    }
}
