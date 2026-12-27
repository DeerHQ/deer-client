package deer.client.analysis.lineage;

import deer.client.analysis.impact.ImpactAnalysis;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.sql.ColumnLineage;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Costruisce il grafo del lineage di uno schema: legge con
 * {@link ColumnLineage} il sorgente di viste, procedure, funzioni, trigger e
 * package, e gli script della cartella degli script. Le colonne del catalogo
 * servono a sciogliere {@code *} e i nomi senza qualificatore.
 */
public final class Lineage {
    private Lineage() {}

    /**
     * Un testo da leggere.
     *
     * @param name il nome dell'oggetto, o il percorso dello script
     * @param type {@code VIEW}, {@code PROCEDURE}…, o {@code SQL} per uno script
     * @param relation vero per una vista: una query da sola nel testo ne definisce le colonne
     * @param text il sorgente
     */
    public record Text(String name, String type, boolean relation, String text) {}

    /**
     * Legge catalogo, sorgenti e script e costruisce il grafo.
     *
     * @param catalog il catalogo, anche {@code null}
     * @param schema lo schema in cui si lavora, {@code null} per un database senza schemi
     * @param scriptsFolder la cartella degli script, anche inesistente o {@code null}
     */
    public static CompletableFuture<LineageGraph> load(DatabaseSession session, String catalog, String schema,
            Path scriptsFolder) {
        try {
            var metadata = session.metadata();
            return metadata.schemaModel(catalog, schema).thenCompose(tables -> metadata
                    .search("*", ImpactAnalysis.SOURCE_KINDS, ImpactAnalysis.MAX_SOURCES)
                    .thenCompose(objects -> metadata.read((connection, plugin) -> {
                        List<Text> texts = new ArrayList<>();
                        List<TableInfo> known = new ArrayList<>(tables);
                        for (MetaNode node : objects) {
                            if (schema != null && node.schema() != null && !node.schema().equalsIgnoreCase(schema)) {
                                continue;
                            }
                            boolean view = node.kind() == MetaKind.VIEW || node.kind() == MetaKind.MATERIALIZED_VIEW;
                            if (view && known.stream().noneMatch(t -> t.table().name().equalsIgnoreCase(node.name()))) {
                                // Il modello dello schema ha le sole tabelle: le colonne delle viste servono
                                // a chi le legge con * o senza qualificatore.
                                try {
                                    known.add(plugin.tableInfo(connection, node));
                                } catch (SQLException | RuntimeException e) {
                                    // Senza le sue colonne la vista si legge lo stesso dal testo.
                                }
                            }
                            try {
                                String source = plugin.sourceOf(connection, node);
                                if (source != null && !source.isBlank()) {
                                    texts.add(new Text(node.name(), node.kind().name().replace('_', ' '), view, source));
                                }
                            } catch (SQLException | RuntimeException e) {
                                // Un sorgente che non si legge non ferma gli altri.
                            }
                        }
                        ImpactAnalysis.scriptTexts(scriptsFolder).forEach((file, text) -> texts.add(
                                new Text(file, "SQL", false, text)));
                        return build(plugin.flavor(), schema, known, texts);
                    })));
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /**
     * Costruisce il grafo da ciò che è già stato letto.
     *
     * @param flavor il dialetto dei testi
     * @param schema lo schema in cui si lavora, anche {@code null}
     * @param tables le tabelle e le viste del catalogo con le loro colonne
     * @param texts i sorgenti e gli script
     */
    public static LineageGraph build(SqlFlavor flavor, String schema, List<TableInfo> tables, List<Text> texts) {
        Names names = new Names(schema, tables);
        Map<String, LineageGraph.Link> links = new LinkedHashMap<>();
        int unreadable = 0;
        for (Text t : texts) {
            ColumnLineage.Result result = ColumnLineage.of(flavor, t.text(), names::columns,
                    new ColumnLineage.Container(null, t.name(), t.relation()));
            if (!result.errors().isEmpty()) {
                unreadable++;
            }
            for (ColumnLineage.Edge e : result.edges()) {
                ColumnKey from = names.key(e.from());
                ColumnKey to = names.key(e.to());
                if (from.equals(to)) {
                    continue;
                }
                // Lo stesso arco detto da più testi si tiene una volta per testo.
                links.putIfAbsent(from + "\u0001" + to + "\u0001" + e.use() + "\u0001" + t.name().toLowerCase(Locale.ROOT),
                        new LineageGraph.Link(from, to, e.use(), t.name(), t.type(), e.line()));
            }
        }
        return new LineageGraph(List.copyOf(links.values()), names.known(), unreadable);
    }

    /** I nomi del catalogo: le colonne di ogni oggetto, e come si scrivono. */
    private static final class Names {
        private final String schema;
        private final Map<String, TableInfo> byName = new HashMap<>();
        private final List<ColumnKey> known = new ArrayList<>();

        Names(String schema, List<TableInfo> tables) {
            this.schema = schema == null ? "" : schema;
            for (TableInfo t : tables) {
                byName.putIfAbsent(t.table().name().toLowerCase(Locale.ROOT), t);
                for (ColumnDef c : t.columns()) {
                    known.add(new ColumnKey("", t.table().name(), c.name()));
                }
            }
        }

        List<ColumnKey> known() {
            return known;
        }

        private boolean local(String s) {
            return s == null || s.isEmpty() || s.equalsIgnoreCase(schema);
        }

        List<String> columns(String s, String object) {
            TableInfo t = local(s) ? byName.get(object.toLowerCase(Locale.ROOT)) : null;
            return t == null ? List.of() : t.columns().stream().map(ColumnDef::name).toList();
        }

        ColumnKey key(ColumnLineage.Column c) {
            if (!local(c.schema())) {
                return new ColumnKey(c.schema(), c.object(), c.column());
            }
            TableInfo t = byName.get(c.object().toLowerCase(Locale.ROOT));
            if (t == null) {
                return new ColumnKey("", c.object(), c.column());
            }
            String column = t.columns().stream().map(ColumnDef::name).filter(n -> n.equalsIgnoreCase(c.column()))
                    .findFirst().orElse(c.column());
            return new ColumnKey("", t.table().name(), column);
        }
    }
}
