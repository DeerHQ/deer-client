package deer.client.analysis.impact;

import deer.client.analysis.lineage.ColumnKey;
import deer.client.analysis.lineage.Lineage;
import deer.client.analysis.lineage.LineageGraph;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DependencyDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.SqlNames;
import deer.client.db.TableInfo;
import deer.client.db.TriggerDef;
import deer.client.engine.DatabaseSession;
import deer.client.sql.ColumnLineage.Use;
import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * L'analisi d'impatto: prima di cambiare o togliere una tabella o una
 * colonna, che cosa la usa. Dal catalogo del database (certo): oggetti
 * che dipendono dalla tabella, trigger, chiavi esterne, indici. Dal testo
 * (probabile): viste, procedure, funzioni e trigger il cui sorgente nomina
 * l'oggetto, script nella cartella degli script e modelli SQL salvati.
 */
public final class ImpactAnalysis {
    /** Oggetti massimi di cui si legge il sorgente, uno alla volta: oltre, l'analisi dice di essere parziale. */
    public static final int MAX_SOURCES = 5_000;
    /** File massimi letti nella cartella degli script. */
    static final int MAX_FILES = 5_000;
    /** Dimensione massima di uno script letto. */
    static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    /** I tipi di oggetto con un sorgente in cui cercare. */
    public static final Set<MetaKind> SOURCE_KINDS = Set.of(MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW, MetaKind.PROCEDURE,
            MetaKind.FUNCTION, MetaKind.TRIGGER, MetaKind.PACKAGE);

    private ImpactAnalysis() {}

    /**
     * Tutta l'analisi: catalogo e sorgenti del database, poi file e modelli.
     *
     * @param scriptsFolder la cartella degli script, anche inesistente
     * @param savedSql i testi SQL salvati, modelli e query preferite, per nome
     */
    public static CompletableFuture<List<Finding>> analyze(DatabaseSession session, ImpactTarget target,
            Path scriptsFolder, Map<String, String> savedSql) {
        try {
            var metadata = session.metadata();
            return metadata.search("*", SOURCE_KINDS, 0).thenCompose(objects -> metadata.read(
                    (connection, plugin) -> database(connection, plugin, target, objects))).thenApply(db -> {
                        List<Finding> out = new ArrayList<>(db);
                        out.addAll(scripts(scriptsFolder, target));
                        out.addAll(savedSql(savedSql, target));
                        return out;
                    }).thenCompose(found -> {
                        if (!target.isColumn()) {
                            return CompletableFuture.completedFuture(found);
                        }
                        // Il lineage aggiunge ciò che il nome non dice: le colonne derivate, anche più viste più in là.
                        return Lineage.load(session, target.catalog(), target.schema(), scriptsFolder)
                                .handle((graph, error) -> {
                                    if (graph != null) {
                                        found.addAll(lineage(graph, target, found));
                                    }
                                    return found;
                                });
                    });
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** La parte del database, con una connessione aperta. */
    public static List<Finding> database(Connection connection, DatabasePlugin plugin, ImpactTarget target,
            List<MetaNode> objects) throws SQLException {
        List<Finding> out = new ArrayList<>();
        MetaNode table = target.tableNode();
        Set<String> seen = new HashSet<>();

        TableInfo info = plugin.tableInfo(connection, table);
        for (ForeignKeyDef fk : info.foreignKeys()) {
            if (!target.isColumn() || containsIgnoreCase(fk.columns(), target.column())) {
                out.add(new Finding(Finding.Category.FOREIGN_KEY, fk.name().isEmpty() ? "→ " + fk.refTable() : fk.name(),
                        "FOREIGN KEY", true, new Finding.Technical("(" + String.join(", ", fk.columns()) + ") → "
                                + qualified(fk.refSchema(), fk.refTable()) + " ("
                                + String.join(", ", fk.refColumns()) + ")"), List.of()));
            }
        }
        for (ReferenceDef ref : safe(() -> plugin.references(connection, table))) {
            ForeignKeyDef fk = ref.key();
            if (!target.isColumn() || containsIgnoreCase(fk.refColumns(), target.column())) {
                out.add(new Finding(Finding.Category.FOREIGN_KEY, fk.name().isEmpty()
                        ? qualified(ref.schema(), ref.table()) : fk.name(), "FOREIGN KEY", true,
                        new Finding.Technical(qualified(ref.schema(), ref.table()) + " ("
                                + String.join(", ", fk.columns()) + ") → (" + String.join(", ", fk.refColumns())
                                + ")"), List.of()));
            }
        }
        if (!info.primaryKey().isEmpty() && (!target.isColumn()
                || containsIgnoreCase(info.primaryKey(), target.column()))) {
            out.add(new Finding(Finding.Category.INDEX, "PRIMARY KEY", "PRIMARY KEY", true,
                    new Finding.Technical("(" + String.join(", ", info.primaryKey()) + ")"), List.of()));
        }
        List<IndexDef> indexes = info.indexes().isEmpty()
                ? safe(() -> plugin.indexes(connection, table)) : info.indexes();
        for (IndexDef ix : indexes) {
            boolean inKeys = !target.isColumn() || containsIgnoreCase(ix.columns(), target.column());
            if (inKeys || SqlNames.mentions(ix.predicate(), target.column(), plugin)) {
                out.add(new Finding(Finding.Category.INDEX, ix.name(), ix.unique() ? "UNIQUE INDEX" : "INDEX",
                        inKeys, new Finding.Technical(ix.description()), List.of()));
            }
        }

        for (DependencyDef d : safe(() -> plugin.dependenciesOf(connection, table))) {
            if (!d.usedBy()) {
                continue;
            }
            seen.add(key(d.schema(), d.name()));
            String source = source(connection, plugin, objects, d.schema(), d.name());
            if (target.isColumn() && source != null && !TextMentions.mentions(source, target.column())) {
                out.add(new Finding(Finding.Category.OBJECT, qualified(d.schema(), d.name()), d.type(), false,
                        Finding.Reason.of(ImpactNote.COLUMN_NOT_IN_SOURCE), List.of()));
            } else {
                out.add(new Finding(Finding.Category.OBJECT, qualified(d.schema(), d.name()), d.type(), true,
                        Finding.Reason.of(ImpactNote.IN_CATALOG), source == null ? List.of()
                                : target.isColumn() ? TextMentions.lines(source, target.column())
                                        : tableLines(source, target)));
            }
        }
        for (TriggerDef t : safe(() -> plugin.triggersOf(connection, table))) {
            seen.add(key(target.schema(), t.name()));
            boolean onColumn = !target.isColumn() || TextMentions.mentions(t.source(), target.column());
            out.add(new Finding(Finding.Category.OBJECT, t.name(), "TRIGGER", onColumn,
                    Finding.Reason.of(onColumn ? ImpactNote.TRIGGER : ImpactNote.TRIGGER_WITHOUT_COLUMN,
                            (t.timing() + " " + t.event()).strip()), target.isColumn()
                                    ? TextMentions.lines(t.source(), target.column()) : List.of()));
        }

        // Il resto dal testo: ciò che il catalogo non dice è solo probabile.
        List<MetaNode> unread = objects.subList(Math.min(objects.size(), MAX_SOURCES), objects.size());
        if (!unread.isEmpty()) {
            out.add(new Finding(Finding.Category.OBJECT, "…", "", false,
                    Finding.Reason.of(ImpactNote.NOT_READ, unread.size()), List.of()));
        }
        for (MetaNode node : objects.subList(0, objects.size() - unread.size())) {
            if (seen.contains(key(node.schema(), node.name()))) {
                continue;
            }
            String source;
            try {
                source = plugin.sourceOf(connection, node);
            } catch (SQLException | RuntimeException e) {
                continue;
            }
            List<Integer> named = tableLines(source, target);
            if (named.isEmpty()) {
                continue;
            }
            if (target.isColumn() && !TextMentions.mentions(source, target.column())) {
                continue;
            }
            seen.add(key(node.schema(), node.name()));
            out.add(new Finding(Finding.Category.OBJECT, qualified(node.schema(), node.name()),
                    node.kind().name().replace('_', ' '), false,
                    Finding.Reason.of(ImpactNote.SOURCE_NAMES, target.label()),
                    target.isColumn() ? TextMentions.lines(source, target.column()) : named));
        }
        return out;
    }

    @FunctionalInterface
    private interface Read<T> {
        List<T> read() throws SQLException;
    }

    /** Una lettura facoltativa del catalogo: se il motore non la sa fare, l'analisi va avanti senza. */
    private static <T> List<T> safe(Read<T> read) {
        try {
            return read.read();
        } catch (SQLException | RuntimeException e) {
            return List.of();
        }
    }

    /** Il sorgente di un oggetto della lista, se c'è; null se non si legge. */
    private static String source(Connection connection, DatabasePlugin plugin, List<MetaNode> objects, String schema,
            String name) {
        for (MetaNode n : objects) {
            if (n.name().equalsIgnoreCase(name) && (schema == null || n.schema() == null
                    || n.schema().equalsIgnoreCase(schema))) {
                try {
                    return plugin.sourceOf(connection, n);
                } catch (SQLException | RuntimeException e) {
                    return null;
                }
            }
        }
        return null;
    }

    /** Gli script della cartella (e sottocartelle) che nominano l'oggetto. */
    public static List<Finding> scripts(Path folder, ImpactTarget target) {
        List<Finding> out = new ArrayList<>();
        scriptTexts(folder).forEach((file, text) -> {
            List<Integer> lines = matches(text, target);
            if (!lines.isEmpty()) {
                out.add(new Finding(Finding.Category.SCRIPT, file, "SQL", false,
                        Finding.Reason.of(ImpactNote.SCRIPT_NAMES, target.label()), lines));
            }
        });
        return out;
    }

    /**
     * I file {@code .sql} della cartella degli script e delle sue sottocartelle,
     * entro i limiti di numero e di dimensione.
     *
     * @param folder la cartella, anche inesistente o {@code null}
     * @return il testo di ogni file, per percorso relativo alla cartella
     */
    public static Map<String, String> scriptTexts(Path folder) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (folder == null || !Files.isDirectory(folder)) {
            return out;
        }
        try (Stream<Path> files = Files.walk(folder, 8)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql"))
                    .limit(MAX_FILES).toList()) {
                String text = read(file);
                if (text != null) {
                    out.put(folder.relativize(file).toString(), text);
                }
            }
        } catch (IOException | RuntimeException e) {
            // Una cartella illeggibile non ferma l'analisi.
        }
        return out;
    }

    /** Come {@link #lineage(LineageGraph, ImpactTarget, List)}, senza altre voci già trovate. */
    public static List<Finding> lineage(LineageGraph graph, ImpactTarget target) {
        return lineage(graph, target, List.of());
    }

    /**
     * Le colonne che prendono il valore dalla colonna, in qualunque numero di
     * passaggi, e gli oggetti e gli script che leggono una di quelle, o la
     * colonna stessa, senza nominarla: per esempio con {@code *}. Comprende
     * anche le viste che leggono le righe di una vista filtrata dalla colonna.
     *
     * @param found le voci già trovate: chi c'è già non si ripete
     */
    public static List<Finding> lineage(LineageGraph graph, ImpactTarget target, List<Finding> found) {
        if (!target.isColumn()) {
            return List.of();
        }
        var root = graph.find(target.schema(), target.table(), target.column());
        if (root.isEmpty()) {
            return List.of();
        }
        List<Finding> out = new ArrayList<>();
        LineageGraph.Trace trace = graph.downstream(root.get());
        for (LineageGraph.Step step : trace.steps()) {
            LineageGraph.Link link = trace.linkTo(step.column()).orElse(null);
            boolean direct = step.column().wholeObject() && step.depth() < 2;
            if (link == null || direct && listed(found, step.column())) {
                continue;
            }
            Finding.Reason detail;
            if (direct) {
                detail = Finding.Reason.of(step.filter() ? ImpactNote.FILTERS_UNNAMED : ImpactNote.READS_UNNAMED);
            } else if (step.column().wholeObject()) {
                detail = Finding.Reason.of(step.filter() ? ImpactNote.FILTERS : ImpactNote.READS, link.from().label());
            } else if (step.depth() == 1) {
                detail = Finding.Reason.of(ImpactNote.VALUE_DIRECT, link.via());
            } else {
                detail = Finding.Reason.of(ImpactNote.VALUE_IN_STEPS, step.depth(), link.via());
            }
            out.add(new Finding(Finding.Category.LINEAGE, step.column().label(), step.column().wholeObject()
                    ? link.viaType() : "COLUMN", false, detail, link.line() > 0 ? List.of(link.line()) : List.of()));
        }
        addViewsAfterFilters(graph, trace, found, out);
        return out;
    }

    /** L'impatto sulle righe passa da una vista alle viste che la leggono. */
    private static void addViewsAfterFilters(LineageGraph graph, LineageGraph.Trace trace, List<Finding> found,
            List<Finding> out) {
        List<ColumnKey> filtered = trace.links().stream()
                .filter(link -> link.use() == Use.FILTER && link.to().wholeObject() && viewLink(link))
                .map(LineageGraph.Link::to).distinct().toList();
        if (filtered.isEmpty()) {
            return;
        }
        Map<ColumnKey, List<LineageGraph.Link>> readers = new LinkedHashMap<>();
        for (LineageGraph.Link link : graph.links()) {
            if (viewLink(link)) {
                readers.computeIfAbsent(whole(link.from()), key -> new ArrayList<>()).add(link);
            }
        }
        Set<ColumnKey> reported = new HashSet<>();
        trace.steps().stream().map(LineageGraph.Step::column).filter(ColumnKey::wholeObject)
                .forEach(reported::add);
        Set<ColumnKey> visited = new HashSet<>(filtered);
        visited.add(whole(trace.root()));
        ArrayDeque<ColumnKey> pending = new ArrayDeque<>(filtered);
        while (!pending.isEmpty()) {
            ColumnKey source = pending.removeFirst();
            for (LineageGraph.Link link : readers.getOrDefault(source, List.of())) {
                ColumnKey view = whole(link.to());
                if (visited.add(view)) {
                    pending.addLast(view);
                    if (!reported.contains(view) && !listed(found, view)) {
                        out.add(new Finding(Finding.Category.LINEAGE, view.label(), link.viaType(), false,
                                Finding.Reason.of(ImpactNote.READS_FILTERED_VIEW, source.label()),
                                link.line() > 0 ? List.of(link.line()) : List.of()));
                    }
                }
            }
        }
    }

    private static ColumnKey whole(ColumnKey column) {
        return new ColumnKey(column.schema(), column.object(), "");
    }

    private static boolean viewLink(LineageGraph.Link link) {
        return link.viaType().equals("VIEW") || link.viaType().equals("MATERIALIZED VIEW");
    }

    /** Vero se l'oggetto o lo script è già tra le voci, anche con il suo schema davanti. */
    private static boolean listed(List<Finding> found, ColumnKey whole) {
        return found.stream().filter(f -> f.category() == Finding.Category.OBJECT
                || f.category() == Finding.Category.SCRIPT).anyMatch(f -> f.name().equalsIgnoreCase(whole.label())
                        || f.category() == Finding.Category.OBJECT && whole.schema().isEmpty()
                                && f.name().toLowerCase(Locale.ROOT).endsWith("." + whole.object()
                                        .toLowerCase(Locale.ROOT)));
    }

    /** I testi SQL salvati (modelli e query preferite) che nominano l'oggetto. */
    public static List<Finding> savedSql(Map<String, String> savedSql, ImpactTarget target) {
        List<Finding> out = new ArrayList<>();
        savedSql.forEach((name, text) -> {
            List<Integer> lines = matches(text, target);
            if (!lines.isEmpty()) {
                out.add(new Finding(Finding.Category.SAVED_SQL, name, "SQL", false,
                        Finding.Reason.of(ImpactNote.SAVED_SQL_NAMES, target.label()), lines));
            }
        });
        return out;
    }

    /** Le righe che nominano l'oggetto: per una colonna, solo nei testi che nominano anche la tabella. */
    static List<Integer> matches(String text, ImpactTarget target) {
        List<Integer> table = tableLines(text, target);
        if (table.isEmpty()) {
            return List.of();
        }
        return target.isColumn() ? TextMentions.lines(text, target.column()) : table;
    }

    /** Le righe che nominano la tabella; per i motori senza schemi, come MySQL, a qualificarla è il database. */
    private static List<Integer> tableLines(String text, ImpactTarget target) {
        String schema = target.schema();
        return TextMentions.tableLines(text, schema == null || schema.isEmpty() ? target.catalog() : schema,
                target.table());
    }

    private static String read(Path file) {
        try {
            if (Files.size(file) > MAX_FILE_BYTES) {
                return null;
            }
            try {
                return Files.readString(file, StandardCharsets.UTF_8);
            } catch (MalformedInputException e) {
                return Files.readString(file, StandardCharsets.ISO_8859_1);
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean containsIgnoreCase(List<String> list, String value) {
        return list.stream().anyMatch(v -> v.equalsIgnoreCase(value));
    }

    private static String key(String schema, String name) {
        return (schema == null ? "" : schema.toLowerCase(Locale.ROOT)) + "\u0000" + name.toLowerCase(Locale.ROOT);
    }

    private static String qualified(String schema, String name) {
        return schema == null || schema.isEmpty() ? name : schema + "." + name;
    }
}
