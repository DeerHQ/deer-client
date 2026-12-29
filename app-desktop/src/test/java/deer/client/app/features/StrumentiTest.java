package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaDocumentation.Format;
import deer.client.app.features.SchemaDocumentation.Model;
import deer.client.app.features.SchemaDocumentation.SourceObject;
import deer.client.app.widgets.ErExport;
import deer.client.app.widgets.ErModel;
import deer.client.app.widgets.ErNote;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import deer.client.engine.DataCompare;
import deer.client.engine.PluginRegistry;
import deer.client.sqltools.builder.QueryDialect;
import deer.client.sqltools.builder.QueryModel;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.JoinType;
import deer.client.sqltools.builder.QueryModel.Operator;
import deer.client.sqltools.builder.QueryModel.Table;
import deer.client.sqltools.builder.QuerySql;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Gli strumenti senza interfaccia: il costruttore di query con il dialetto
 * di ogni motore, la documentazione dello schema, i rapporti dei confronti
 * e le modifiche del diagramma ER.
 */
class StrumentiTest {

    private static DatabasePlugin plugin(String id) {
        return PluginRegistry.load().byId(id).orElseThrow(() -> new AssertionError("manca il plugin " + id));
    }

    private static QueryDialect dialect(DatabasePlugin p) {
        return QueryDialect.of(p::quoteIdentifier, p::stringLiteral, p::limitRows);
    }

    /** clienti c JOIN ordini o, con una condizione su un testo con l'apostrofo e un limite di 10. */
    private static QueryModel ordiniDiRoma() {
        Table c = new Table("c", null, "clienti", List.of("id", "nome", "citta"));
        Table o = new Table("o", null, "ordini", List.of("id", "cliente_id", "importo"));
        return QueryModel.empty().withTable(c).withTable(o)
                .withJoins(List.of(new Join(JoinType.LEFT, "c", "id", "o", "cliente_id")))
                .withColumns(List.of(Column.of("c", "nome"), Column.of("o", "importo")))
                .withConditions(List.of(new Condition("c", "citta", Operator.EQ, "L'Aquila", false)))
                .withLimit(10);
    }

    @Test
    void ilCostruttoreScriveLimiteEStringheNelDialettoDiOgniMotore() {
        Map<String, String> tail = Map.of(
                "sqlite", "WHERE c.citta = 'L''Aquila'\nLIMIT 10",
                "postgresql", "WHERE c.citta = 'L''Aquila'\nLIMIT 10",
                "mysql", "WHERE c.citta = 'L''Aquila'\nLIMIT 10",
                "h2", "WHERE c.citta = 'L''Aquila'\nFETCH FIRST 10 ROWS ONLY",
                "oracle", "WHERE c.citta = 'L''Aquila'\nFETCH FIRST 10 ROWS ONLY");
        for (var e : tail.entrySet()) {
            // Le virgolette dipendono dal motore (MySQL le mette sempre): qui conta il resto.
            String sql = QuerySql.generate(ordiniDiRoma(), dialect(plugin(e.getKey()))).replace("`", "")
                    .replace("\"", "");
            assertTrue(sql.startsWith("SELECT\n"), e.getKey() + ":\n" + sql);
            assertTrue(sql.contains("LEFT JOIN ordini o ON o.cliente_id = c.id")
                    || sql.contains("LEFT JOIN ordini o ON c.id = o.cliente_id"), e.getKey() + ":\n" + sql);
            assertTrue(sql.strip().endsWith(e.getValue()), e.getKey() + ":\n" + sql);
        }
        String server = QuerySql.generate(ordiniDiRoma(), dialect(plugin("sqlserver")));
        assertTrue(server.startsWith("SELECT TOP (10)"), server);
        assertFalse(server.contains("LIMIT"), server);
    }

    @Test
    void unaTabellaConUnNomeStranoSiQuotaComeVuoleIlMotore() {
        Table t = new Table("t", null, "righe ordine", List.of("prezzo unitario"));
        QueryModel m = QueryModel.empty().withTable(t).withColumns(List.of(Column.of("t", "prezzo unitario")));
        assertTrue(QuerySql.generate(m, dialect(plugin("mysql"))).contains("`righe ordine`"));
        assertTrue(QuerySql.generate(m, dialect(plugin("postgresql"))).contains("\"righe ordine\""));
        assertTrue(QuerySql.generate(m, dialect(plugin("sqlserver"))).contains("[righe ordine]"));
    }

    @Test
    void laQueryDelCostruttoreGiraSuSqlite(@TempDir Path dir) throws Exception {
        String sql = QuerySql.generate(ordiniDiRoma(), dialect(plugin("sqlite")));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("q.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, citta TEXT)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER, importo NUMERIC)");
            st.execute("INSERT INTO clienti VALUES (1, 'Ada', 'L''Aquila'), (2, 'Bruno', 'Roma')");
            st.execute("INSERT INTO ordini VALUES (1, 1, 10), (2, 1, 20), (3, 2, 5)");
            int n = 0;
            try (var rs = st.executeQuery(sql)) {
                while (rs.next()) {
                    assertEquals("Ada", rs.getString(1));
                    n++;
                }
            }
            assertEquals(2, n);
        }
    }

    private static Model negozio() {
        TableInfo clienti = Fixtures.clienti("dev");
        TableInfo ordini = Fixtures.ordini("dev");
        return new Model("dev", "Prove", List.of(ordini, clienti),
                List.of(new SourceObject(MetaKind.VIEW, "totali", "SELECT cliente_id, SUM(importo) FROM ordini")),
                List.of(new SourceObject(MetaKind.FUNCTION, "sconto", "")), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>");
    }

    @Test
    void laDocumentazioneHtmlHaTabelleChiaviRiferimentiNeiDueVersiVisteEDiagramma() {
        String html = SchemaDocumentation.html(negozio());
        assertTrue(html.startsWith("<!DOCTYPE html>"));
        assertTrue(html.indexOf("id=\"t-clienti\"") < html.indexOf("id=\"t-ordini\""), "tabelle in ordine di nome");
        assertTrue(html.contains("<code>cliente_id</code> → <a href=\"#t-clienti\">clienti</a>"), html);
        assertTrue(html.contains("<a href=\"#t-ordini\">ordini</a> (<code>cliente_id</code>) → <code>id</code>"));
        assertTrue(html.contains("ON DELETE CASCADE"));
        assertTrue(html.contains("<code>idx_citta</code>"));
        assertTrue(html.contains("<code>VARCHAR(100)</code>"));
        assertTrue(html.contains("<code>DECIMAL(10,2)</code>"));
        assertTrue(html.contains("SELECT cliente_id, SUM(importo) FROM ordini"));
        assertTrue(html.contains("<svg xmlns"));
        assertTrue(html.contains(">sconto <small>"));
    }

    @Test
    void laDocumentazioneSiScriveInCartellaEInMarkdown(@TempDir Path dir) throws Exception {
        List<Path> site = SchemaDocumentation.write(negozio(), Format.HTML_FOLDER, dir.resolve("sito"));
        assertTrue(site.contains(dir.resolve("sito/index.html")));
        assertTrue(site.contains(dir.resolve("sito/er.svg")));
        String pagina = Files.readString(dir.resolve("sito/tabelle/ordini.html"));
        assertTrue(pagina.contains("href=\"clienti.html\""), pagina);
        assertTrue(pagina.contains("href=\"../style.css\""));
        List<Path> md = SchemaDocumentation.write(negozio(), Format.MARKDOWN, dir.resolve("schema.md"));
        assertEquals(List.of(dir.resolve("schema.md"), dir.resolve("schema-er.svg")), md);
        String text = Files.readString(md.getFirst());
        assertTrue(text.contains("| PK `id` | `INTEGER` | NOT NULL |"), text);
        assertTrue(text.contains("- `cliente_id` → clienti (`id`)"), text);
        assertTrue(text.contains("```sql\nSELECT cliente_id"), text);
        assertTrue(text.contains("![") && text.contains("](schema-er.svg)"));
    }

    @Test
    void ilTestoDellUtenteNonRompeLHtml() {
        TableInfo strana = new TableInfo(Fixtures.table(null, "<script>"), List.of(Fixtures.integer("a&b", true, 1)),
                List.of(), List.of(), List.of(), "commento \"citato\"");
        String html = SchemaDocumentation.html(new Model("x", "", List.of(strana), List.of(), List.of(), ""));
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("a&amp;b"));
        assertTrue(html.contains("commento &quot;citato&quot;"));
    }

    @Test
    void ilRapportoDelConfrontoDiSchemiElencaLeDifferenzeELoScript() {
        SchemaComparison.Result r = SchemaComparison.compare(List.of(Fixtures.clienti("dev"), Fixtures.ordini("dev")),
                List.of(Fixtures.clienti("prod")), SchemaComparison.Options.DEFAULT);
        String html = CompareReports.schemaHtml("A · dev", "B · prod", r, "CREATE TABLE ordini (id INTEGER)");
        assertTrue(html.contains("A · dev"));
        assertTrue(html.contains("<tr class=\"added\"><td><strong>ordini</strong>"), html);
        assertTrue(html.contains("CREATE TABLE ordini (id INTEGER)"));
    }

    @Test
    void ilRapportoDelConfrontoDeiDatiEvidenziaLeCelleCambiate() {
        DataCompare.Difference diversa = new DataCompare.Difference(DataCompare.Kind.DIFFERENT, List.of(1L),
                List.of(1L, "Ada", "Roma"), List.of(1L, "Ada", "Milano"), List.of(2));
        DataCompare.Difference sola = new DataCompare.Difference(DataCompare.Kind.ONLY_RIGHT, List.of(3L), null,
                java.util.Arrays.asList(3L, "Carla", null), List.of());
        DataCompare.Result r = new DataCompare.Result(List.of("id", "nome", "citta"), List.of("id", "nome", "citta"),
                List.of(4, 12, 12), List.of(0), List.of(), List.of(), 2, 3, 0, 1, 1, 1, List.of(diversa, sola),
                false);
        String html = CompareReports.dataHtml("sx", "dx", r);
        assertTrue(html.contains("<td class=\"cell-changed\">Roma</td>"), html);
        assertTrue(html.contains("<td class=\"cell-changed\">Milano</td>"));
        assertTrue(html.contains("<span class=\"null\">NULL</span>"));
    }

    @Test
    void ilRapportoDiceLeColonneNonConfrontateELaSolaChiave() {
        DataCompare.Result r = new DataCompare.Result(List.of("id"), List.of("id"), List.of(4), List.of(0),
                List.of("nome", "citta"), List.of("totale"), 3, 3, 0, 0, 0, 3, List.of(), false);
        String html = CompareReports.dataHtml("sx", "dx", r);
        assertTrue(html.contains("solo a sinistra (2): nome, citta"), html);
        assertTrue(html.contains("solo a destra (1): totale"), html);
        assertTrue(html.contains("solo la presenza delle righe"), html);
    }

    @Test
    void leModificheDelDiagrammaDiventanoDdlConLeTabelleInOrdine() {
        ErChangeSet changes = new ErChangeSet(List.of(Fixtures.clienti(null)));
        assertFalse(changes.isDirty());
        String fatture = changes.addTable(new TableSpec(new TableRef(null, null, "fatture"),
                List.of(new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, "")), List.of(),
                List.of(), ""));
        String clienti = ErChangeSet.key(new TableRef(null, null, "clienti"));
        changes.addRelation(fatture, List.of("cliente_id"), clienti, List.of("id"), "fk_fatture_clienti",
                "NO ACTION");
        List<ColumnSpec> cols = new java.util.ArrayList<>(changes.table(clienti).orElseThrow().columns());
        cols.add(new ColumnSpec(null, "email", "VARCHAR", 120, 0, false, "", false, false, ""));
        changes.setColumns(clienti, cols);
        assertTrue(changes.isDirty());
        List<String> ddl = changes.statements(new GenericDdlDialect());
        String all = String.join("\n", ddl).replace("\"", "");
        assertTrue(ddl.getFirst().replace("\"", "").startsWith("CREATE TABLE fatture"), all);
        assertTrue(all.contains("cliente_id INTEGER"), all);
        assertTrue(all.contains("REFERENCES clienti (id)"), all);
        assertTrue(all.contains("ALTER TABLE clienti ADD COLUMN email VARCHAR(120)"), all);
        assertTrue(changes.toModel().tables().stream().anyMatch(t -> t.name().equals("fatture *")
                || t.name().startsWith("fatture")));
        assertThrows(IllegalArgumentException.class, () -> changes.addTable(new TableSpec(
                new TableRef(null, null, "CLIENTI"), List.of(), List.of(), List.of(), "")));
        changes.discard();
        assertFalse(changes.isDirty());
        assertTrue(changes.statements(new GenericDdlDialect()).isEmpty());
    }

    @Test
    void ilDiagrammaSiEsportaInGraphmlEInSvgConLaNotazioneScelta() {
        deer.client.app.widgets.ErModel model = deer.client.app.objects.ErDiagramTab.toModel(
                List.of(Fixtures.clienti(null), Fixtures.ordini(null)), new java.util.HashMap<>());
        String graphml = deer.client.app.widgets.ErExport.graphml(model);
        assertTrue(graphml.startsWith("<?xml"), graphml);
        assertTrue(graphml.contains("<graphml"));
        assertEquals(2, graphml.split("<node ", -1).length - 1, graphml);
        assertEquals(1, graphml.split("<edge ", -1).length - 1, graphml);
        assertTrue(graphml.contains("cliente_id"));
        String crow = deer.client.app.widgets.ErExport.svg(model, deer.client.app.widgets.ErNotation.CROWS_FOOT);
        String idef = deer.client.app.widgets.ErExport.svg(model, deer.client.app.widgets.ErNotation.IDEF1X);
        assertTrue(crow.contains("<svg") && idef.contains("<svg"));
        assertTrue(idef.contains("stroke-dasharray=\"6 4\""), "relazione non identificante tratteggiata");
        assertFalse(crow.contains("stroke-dasharray=\"6 4\""));
    }

    @Test
    void ilGraphmlConservaIlTestoELaPosizioneDelleNote() {
        ErModel model = new ErModel(List.of(), List.of());
        ErNote note = new ErNote("prova", "Nota città 東京 • Δοκιμή\n<&>", 24.5, 80);
        String graphml = ErExport.graphml(model, Map.of(), Map.of(), List.of(note));

        assertTrue(graphml.contains("<data key=\"note\">Nota città 東京 • Δοκιμή\n&lt;&amp;&gt;</data>"), graphml);
        assertTrue(graphml.contains("<y:Geometry x=\"24.50\" y=\"80\""), graphml);
    }

    @Test
    void ilDdlDelDiagrammaGiraSuSqlite(@TempDir Path dir) throws Exception {
        ErChangeSet changes = new ErChangeSet(List.of());
        String a = changes.addTable(new TableSpec(new TableRef(null, null, "autori"),
                List.of(new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, ""),
                        new ColumnSpec(null, "nome", "VARCHAR", 80, 0, true, "", false, false, "")),
                List.of(), List.of(), ""));
        String l = changes.addTable(new TableSpec(new TableRef(null, null, "libri"),
                List.of(new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, "")), List.of(),
                List.of(), ""));
        changes.addRelation(l, List.of("autore_id"), a, List.of("id"), "fk_libri_autori", "CASCADE");
        var columns = changes.table(a).orElseThrow().columns();
        changes.setColumns(a, List.of(columns.getFirst().withName("codice"), columns.get(1)),
                Map.of("id", "codice", "nome", "nome"));
        List<String> ddl = changes.statements(new PluginDdlDialect(plugin("sqlite")));
        assertTrue(ddl.get(0).contains("autori"), String.join("\n", ddl));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("er.db"));
                Statement st = c.createStatement()) {
            for (String s : ddl) {
                st.execute(s);
            }
            st.execute("PRAGMA foreign_keys = ON");
            st.execute("INSERT INTO autori VALUES (1, 'Ada')");
            st.execute("INSERT INTO libri VALUES (1, 1)");
            assertThrows(java.sql.SQLException.class, () -> st.execute("INSERT INTO libri VALUES (2, 99)"));
        }
    }
}
