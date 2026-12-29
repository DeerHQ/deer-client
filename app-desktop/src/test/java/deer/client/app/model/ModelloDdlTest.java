package deer.client.app.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.analysis.model.ModelFile;
import deer.client.analysis.model.ModelReverse;
import deer.client.analysis.model.ModelSchema;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.LogicalType;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlScriptSplitter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il modello logico verso i motori veri: il DDL per PostgreSQL e per SQLite,
 * l'applicazione su un file SQLite e il confronto, che dopo deve essere vuoto.
 */
class ModelloDdlTest {

    private static DatabasePlugin plugin(String id) {
        return PluginRegistry.load().byId(id).orElseThrow();
    }

    static DataModel negozio() {
        Entity clienti = new Entity("clienti", "Le persone che comprano", 40, 60, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                new Attribute("nome", "text(80)", true, "", "Nome e cognome"),
                Attribute.of("email", LogicalType.text(200), false),
                new Attribute("attivo", "boolean", true, "1", "")), List.of("id"),
                List.of(new DataModel.Unique("uq_clienti_email", List.of("email"))), List.of());
        Entity ordini = new Entity("ordini", "", 400, 60, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.BIGINT), true),
                Attribute.of("cliente_id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                Attribute.of("importo", LogicalType.decimal(10, 2), false),
                Attribute.of("creato", LogicalType.of(LogicalType.Kind.TIMESTAMP), true),
                Attribute.of("codice", LogicalType.of(LogicalType.Kind.UUID), false),
                Attribute.of("dettagli", LogicalType.of(LogicalType.Kind.JSON), false)), List.of("id"),
                List.of(), List.of(new DataModel.Index("ix_ordini_creato", false, List.of("creato"))));
        Entity prodotti = Entity.of("prodotti", List.of(
                Attribute.of("sku", LogicalType.text(20), true),
                Attribute.of("foto", LogicalType.of(LogicalType.Kind.BINARY), false),
                Attribute.of("prezzo", LogicalType.of(LogicalType.Kind.DOUBLE), false),
                Attribute.of("uscita", LogicalType.of(LogicalType.Kind.DATE), false)), List.of("sku"));
        Entity profili = Entity.of("profili", List.of(
                Attribute.of("cliente_id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                Attribute.of("bio", LogicalType.text(0), false)), List.of("cliente_id"));
        Entity tessere = Entity.of("tessere", List.of(
                Attribute.of("numero", LogicalType.text(16), true),
                Attribute.of("cliente_id", LogicalType.of(LogicalType.Kind.INTEGER), false)), List.of("numero"));
        return new DataModel(DataModel.FORMAT, "Negozio", List.of(ordini, clienti, prodotti, profili, tessere),
                List.of(new Relationship("fk_ordini_clienti", "ordini", List.of("cliente_id"), "clienti",
                        List.of("id"), Cardinality.ONE_TO_MANY, "CASCADE", null, null),
                        new Relationship("fk_profili_clienti", "profili", List.of("cliente_id"), "clienti",
                                List.of("id"), Cardinality.ONE_TO_ONE, null, null, null),
                        new Relationship("fk_tessere_clienti", "tessere", List.of("cliente_id"), "clienti",
                                List.of("id"), Cardinality.ONE_TO_ONE, "SET NULL", null, null),
                        new Relationship("righe", "ordini", List.of(), "prodotti", List.of(),
                                Cardinality.MANY_TO_MANY, null, null, "ordini_prodotti")),
                List.of());
    }

    @Test
    void ilDdlPerPostgresqlUsaITipiDelMotore() {
        String ddl = ModelSchema.ddl(negozio(), plugin("postgresql"), null, "negozio");
        assertTrue(ddl.contains("CREATE TABLE \"negozio\".\"clienti\""), ddl);
        assertTrue(ddl.contains("\"codice\" UUID"), ddl);
        assertTrue(ddl.contains("\"dettagli\" JSONB"), ddl);
        assertTrue(ddl.contains("\"bio\" TEXT"), ddl);
        assertTrue(ddl.contains("\"foto\" BYTEA"), ddl);
        assertTrue(ddl.contains("\"importo\" DECIMAL(10,2)"), ddl);
        assertTrue(ddl.contains("\"nome\" VARCHAR(80) NOT NULL"), ddl);
        assertTrue(ddl.contains("\"attivo\" BOOLEAN DEFAULT 1 NOT NULL"), ddl);
        assertTrue(ddl.contains("CREATE UNIQUE INDEX \"uq_clienti_email\""), ddl);
        assertTrue(ddl.contains("CREATE UNIQUE INDEX \"fk_tessere_clienti_uq\""), ddl);
        assertFalse(ddl.contains("fk_profili_clienti_uq"), "la 1:1 sulla chiave primaria non chiede un indice: " + ddl);
        assertTrue(ddl.contains("COMMENT ON TABLE \"negozio\".\"clienti\" IS 'Le persone che comprano'"), ddl);
        assertTrue(ddl.contains("ON DELETE CASCADE"), ddl);
        // I padri prima dei figli, la tabella di collegamento dopo le due entità.
        assertTrue(ddl.indexOf("TABLE \"negozio\".\"clienti\"") < ddl.indexOf("TABLE \"negozio\".\"ordini\""), ddl);
        assertTrue(ddl.indexOf("TABLE \"negozio\".\"prodotti\"") < ddl.indexOf("TABLE \"negozio\".\"ordini_prodotti\""),
                ddl);
        assertTrue(ddl.contains("PRIMARY KEY (\"ordini_id\", \"prodotti_sku\")"), ddl);
    }

    /** Trino non ha chiavi, indici né valori predefiniti: lo script li dice e non prova a crearli. */
    @Test
    void ilDdlPerTrinoCreaSoloCioCheIlMotoreHaEDiceIlResto() {
        DatabasePlugin trino = plugin("trino");
        String ddl = ModelSchema.ddl(negozio(), trino, "memory", "negozio");
        List<String> statements = new SqlScriptSplitter(trino.flavor()).split(ddl).stream().map(s -> s.text().lines()
                .filter(l -> !l.startsWith("--")).collect(Collectors.joining("\n")).strip())
                .filter(s -> !s.isEmpty()).toList();
        assertEquals(6, statements.size(), ddl);
        for (String s : statements) {
            assertTrue(s.startsWith("CREATE TABLE \"memory\".\"negozio\""), s);
            assertFalse(s.contains("KEY") || s.contains("DEFAULT") || s.contains("BLOB") || s.contains("CLOB"), s);
        }
        assertTrue(ddl.contains("\"foto\" VARBINARY"), ddl);
        assertTrue(ddl.contains("\"nome\" VARCHAR(80) NOT NULL COMMENT 'Nome e cognome'"), ddl);
        assertTrue(ddl.contains("connettore"), "lo script dice ciò che dipende dal catalogo: " + ddl);

        List<String> limits = ModelSchema.limits(negozio(), trino).stream().map(Explanation::message).toList();
        limits.forEach(l -> assertTrue(ddl.contains("-- " + l), l + "\nnon è in\n" + ddl));
        // Sei chiavi primarie, cinque esterne, due vincoli di unicità, un indice e un valore predefinito.
        assertEquals(15, limits.size(), String.join("\n", limits));
        assertTrue(limits.contains("«ordini» resta senza la chiave esterna «fk_ordini_clienti» (cliente_id) verso "
                + "«clienti»: il motore accetta valori che lì non ci sono."), String.join("\n", limits));
        assertEquals(List.of(), ModelSchema.limits(negozio(), plugin("postgresql")));
    }

    /** DuckDB rifiuta CASCADE e SET NULL: si dice prima di creare la prima tabella, anche dal confronto. */
    @Test
    void leAzioniCheDuckdbRifiutaSiDiconoPrimaDiEseguire() {
        DatabasePlugin duck = plugin("duckdb");
        List<String> rejected = ModelSchema.rejected(negozio(), duck).stream().map(Explanation::message).toList();
        assertEquals(List.of("«ordini»: il motore non accetta ON DELETE CASCADE nella chiave esterna "
                + "«fk_ordini_clienti» verso «clienti».", "«tessere»: il motore non accetta ON DELETE SET NULL nella "
                + "chiave esterna «fk_tessere_clienti» verso «clienti»."), rejected);
        String ddl = ModelSchema.ddl(negozio(), duck, null, "main");
        rejected.forEach(r -> assertTrue(ddl.contains("-- " + r), ddl));
        assertTrue(ddl.contains("ON DELETE CASCADE"), "il vincolo non si toglie da solo: " + ddl);
        assertEquals(rejected, ModelCompare.compare(negozio(), List.of(), duck, null, "main", false).rejected().stream()
                .map(Explanation::message).toList());

        DataModel links = negozio().withRelationship(new Relationship("righe", "ordini", List.of(), "prodotti",
                List.of(), Cardinality.MANY_TO_MANY, "CASCADE", null, "ordini_prodotti"));
        assertEquals(4, ModelSchema.rejected(links, duck).size(), "la N:M ha due chiavi");
        for (String engine : List.of("postgresql", "sqlite", "mysql")) {
            assertEquals(List.of(), ModelSchema.rejected(links, plugin(engine)), engine);
        }
    }

    @Test
    void ilDdlPerSqliteSiApplicaEIlConfrontoPoiEVuoto(@TempDir Path dir) throws Exception {
        DatabasePlugin sqlite = plugin("sqlite");
        DataModel model = negozio();
        String ddl = ModelSchema.ddl(model, sqlite, null, null);
        assertTrue(ddl.contains("\"bio\" TEXT"), ddl);
        assertFalse(ddl.contains("COMMENT ON"), "SQLite non ha COMMENT ON: " + ddl);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("modello.db"))) {
            // Prima del DDL il confronto vede cinque tabelle da creare più la tabella di collegamento.
            ModelCompare.Comparison before = ModelCompare.compare(model, read(c, sqlite), sqlite, null, null, false);
            assertEquals(6, before.result().differences().size());
            run(c, ddl);
            ModelCompare.Comparison after = ModelCompare.compare(model, read(c, sqlite), sqlite, null, null, false);
            assertTrue(after.isEmpty(), "differenze dopo il DDL: " + after.result().differences());
            assertEquals("", after.script());
            try (Statement st = c.createStatement()) {
                st.execute("PRAGMA foreign_keys = ON");
                st.execute("INSERT INTO clienti (id, nome) VALUES (1, 'Ada')");
                st.execute("INSERT INTO ordini (id, cliente_id, creato) VALUES (1, 1, '2026-01-01')");
            }
        }
    }

    @Test
    void sqliteApplicaEntrambeLeChiaviEsterneDiUnCiclo() throws Exception {
        DatabasePlugin sqlite = plugin("sqlite");
        LogicalType integer = LogicalType.of(LogicalType.Kind.INTEGER);
        Attribute id = Attribute.of("id", integer, true);
        DataModel model = DataModel.empty("Ciclo")
                .withEntity(Entity.of("a", List.of(id, Attribute.of("b_id", integer, false)), List.of("id")))
                .withEntity(Entity.of("b", List.of(id, Attribute.of("a_id", integer, false)), List.of("id")))
                .withRelationship(Relationship.oneToMany("fk_a_b", "a", List.of("b_id"), "b", List.of("id")))
                .withRelationship(Relationship.oneToMany("fk_b_a", "b", List.of("a_id"), "a", List.of("id")));

        String ddl = ModelSchema.ddl(model, sqlite, null, null);
        String migration = ModelCompare.compare(model, List.of(), sqlite, null, null, false).script();
        for (String script : List.of(ddl, migration)) {
            try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:");
                    Statement st = c.createStatement()) {
                st.execute("PRAGMA foreign_keys = ON");
                run(c, script);
                assertThrows(SQLException.class, () -> st.execute("INSERT INTO a VALUES (1, 999)"), script);
                assertThrows(SQLException.class, () -> st.execute("INSERT INTO b VALUES (1, 999)"), script);
                ModelCompare.Comparison comparison = ModelCompare.compare(model, read(c, sqlite), sqlite,
                        null, null, false);
                assertTrue(comparison.isEmpty(), comparison.result().differences().toString());
            }
        }
    }

    @Test
    void loScriptDiAllineamentoPortaIlDatabaseAlModello(@TempDir Path dir) throws Exception {
        DatabasePlugin sqlite = plugin("sqlite");
        DataModel model = negozio();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("allinea.db"))) {
            // Il database ha già clienti senza email, e una tabella che il modello non conosce.
            run(c, "CREATE TABLE clienti (id INTEGER NOT NULL, nome VARCHAR(80) NOT NULL, attivo BOOLEAN DEFAULT 1"
                    + " NOT NULL, PRIMARY KEY (id));\nCREATE TABLE vecchia (x INTEGER);");
            ModelCompare.Comparison cmp = ModelCompare.compare(model, read(c, sqlite), sqlite, null, null, false);
            assertFalse(cmp.isEmpty());
            assertTrue(cmp.script().contains("ADD COLUMN \"email\" VARCHAR(200)"), cmp.script());
            assertTrue(cmp.script().contains("-- DROP TABLE \"vecchia\""), cmp.script());
            run(c, cmp.script());
            ModelCompare.Comparison after = ModelCompare.compare(model, read(c, sqlite), sqlite, null, null, false);
            assertEquals(List.of("vecchia"), after.result().differences().stream()
                    .map(deer.client.app.features.SchemaComparison.TableDifference::name).toList(),
                    after.result().differences().toString());
        }
    }

    @Test
    void ilModelloRicavatoDaUnoSchemaRitornaUgualeAlloSchema(@TempDir Path dir) throws Exception {
        DatabasePlugin sqlite = plugin("sqlite");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("inverso.db"))) {
            run(c, ModelSchema.ddl(negozio(), sqlite, null, null));
            ModelReverse.Result reversed = ModelReverse.fromTables("inverso", read(c, sqlite), sqlite);
            DataModel model = reversed.model();
            assertEquals(6, model.entities().size(), model.toString());
            Relationship profili = model.relationship("fk_profili_clienti").orElseThrow();
            assertEquals(Cardinality.ONE_TO_ONE, profili.cardinality());
            assertEquals("decimal(10,2)", model.entity("ordini").orElseThrow().attribute("importo").orElseThrow()
                    .type());
            ModelCompare.Comparison cmp = ModelCompare.compare(model, read(c, sqlite), sqlite, null, null, false);
            assertTrue(cmp.isEmpty(), cmp.result().differences().toString());
        }
    }

    @Test
    void ilModelloSqliteConservaLeChiaviPrimarieConValoriNulli(@TempDir Path dir) throws Exception {
        DatabasePlugin sqlite = plugin("sqlite");
        try (Connection source = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("sedi.db"));
                Connection target = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("copia.db"))) {
            run(source, """
                    CREATE TABLE personale(id INTEGER PRIMARY KEY, cognome TEXT UNIQUE);
                    INSERT INTO personale VALUES(1, 'Blu');
                    CREATE TABLE sedi(via TEXT, civico INTEGER, PRIMARY KEY(via, civico));
                    INSERT INTO sedi VALUES('Via Blu', NULL);
                    CREATE TABLE codici(codice TEXT NOT NULL PRIMARY KEY);
                    """);
            List<TableInfo> tables = read(source, sqlite);
            DataModel model = ModelReverse.fromTables("sedi", tables, sqlite).model();
            model = ModelFile.fromJson(ModelFile.toJson(model));
            var comparison = ModelCompare.compare(model, tables, sqlite, null, null, false);
            assertTrue(comparison.isEmpty(), comparison.script());
            String postgresDdl = ModelSchema.ddl(model, plugin("postgresql"), null, null);
            assertTrue(postgresDdl.contains("\"civico\" INTEGER NOT NULL"), postgresDdl);
            run(target, ModelSchema.ddl(model, sqlite, null, null));
            run(target, "INSERT INTO sedi VALUES('Via Blu', NULL); INSERT INTO personale(cognome) VALUES('Blu');");
            SQLException required = assertThrows(SQLException.class,
                    () -> run(target, "INSERT INTO codici VALUES(NULL);"));
            assertTrue(required.getMessage().contains("NOT NULL constraint failed: codici.codice"));
            try (Statement query = target.createStatement();
                    var rows = query.executeQuery("SELECT civico, id FROM sedi CROSS JOIN personale")) {
                assertTrue(rows.next());
                assertNull(rows.getObject("civico"));
                assertEquals(1, rows.getInt("id"));
            }
        }
    }

    /** Un vincolo che vale solo per alcune righe non entra nel modello, che lo farebbe valere per tutte. */
    @Test
    void unIndiceConUnaCondizioneRestaFuoriDalModello(@TempDir Path dir) throws Exception {
        DatabasePlugin sqlite = plugin("sqlite");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("parziale.db"))) {
            run(c, ModelSchema.ddl(negozio(), sqlite, null, null)
                    + "\nCREATE UNIQUE INDEX nome_attivi ON clienti (nome) WHERE attivo;"
                    + "\nCREATE UNIQUE INDEX nome_minuscolo ON clienti (lower(nome));"
                    + "\nCREATE INDEX nome_dopo ON clienti (nome DESC);");
            ModelReverse.Result reversed = ModelReverse.fromTables("inverso", read(c, sqlite), sqlite);
            String clienti = reversed.model().entity("clienti").orElseThrow().toString();
            assertFalse(clienti.contains("nome_attivi") || clienti.contains("nome_minuscolo"), clienti);
            assertTrue(clienti.contains("nome_dopo"), clienti);
            List<String> notes = reversed.notes().stream().map(deer.client.core.Explanation::message)
                    .filter(n -> n.contains("indice")).sorted().toList();
            assertEquals(2, notes.size(), notes.toString());
            assertTrue(notes.getFirst().contains("nome_attivi") && notes.getFirst().contains("WHERE attivo"),
                    notes.toString());
            ModelCompare.Comparison cmp = ModelCompare.compare(reversed.model(), read(c, sqlite), sqlite, null, null,
                    false);
            assertTrue(cmp.isEmpty(), cmp.result().differences().toString());
        }
    }

    /** Precisione e scala come sono dove il motore le ammette; altrove un decimale che tiene gli stessi valori. */
    @Test
    void iDecimaliTengonoPrecisioneEScala() {
        DataModel m = new DataModel(DataModel.FORMAT, "misure", List.of(Entity.of("misure", List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                Attribute.of("libero", LogicalType.of(LogicalType.Kind.DECIMAL), false),
                Attribute.of("prezzo", LogicalType.decimal(2, 5), false),
                Attribute.of("arrotondato", LogicalType.decimal(4, -2), false)), List.of("id"))), List.of(), List.of());
        String pg = ModelSchema.ddl(m, plugin("postgresql"), null, null);
        assertTrue(pg.contains("\"libero\" NUMERIC,") && pg.contains("\"prezzo\" DECIMAL(2,5)")
                && pg.contains("\"arrotondato\" DECIMAL(4,-2)"), pg);
        String duck = ModelSchema.ddl(m, plugin("duckdb"), null, null);
        assertTrue(duck.contains("\"prezzo\" DECIMAL(5,5)") && duck.contains("\"arrotondato\" DECIMAL(6,0)"), duck);
    }

    @Test
    void ilPdfDelDiagrammaEUnPdfConLaTabellaDeiRiferimenti() {
        String svg = """
                <?xml version="1.0" encoding="UTF-8"?>
                <svg xmlns="http://www.w3.org/2000/svg" width="200" height="100" viewBox="-20 -20 200 100" font-size="12">
                <rect x="-20" y="-20" width="200" height="100" fill="#ffffff"/>
                <g fill="none" stroke="#6e7781" stroke-width="1.3"><path d="M0 0 C10 10 20 10 30 0" stroke-dasharray="6 4"/>
                <line x1="0" y1="0" x2="5" y2="5"/><circle cx="3" cy="3" r="4" fill="#ffffff"/></g>
                <rect x="40" y="0" width="100" height="40" rx="6" fill="#ffffff" stroke="#d0d7de"/>
                <path d="M40 22 V6 Q40 0 46 0 H134 Q140 0 140 6 V22 Z" fill="#eef3f9" stroke="#d0d7de"/>
                <text x="52" y="17" fill="#1f2328" font-weight="bold">città (prova)</text>
                <text x="45" y="35" fill="#b35900">◆</text>
                <text x="135" y="35" fill="#6e7781" text-anchor="end">decimal(10,2)</text>
                </svg>
                """;
        byte[] pdf = deer.client.app.widgets.ErPdf.fromSvg(svg);
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(text.startsWith("%PDF-1.4"));
        assertTrue(text.endsWith("%%EOF\n"));
        int startxref = Integer.parseInt(text.substring(text.lastIndexOf("startxref") + 10, text.lastIndexOf("%%EOF"))
                .strip());
        assertTrue(text.startsWith("xref", startxref), "startxref punta alla tabella");
        // Ogni oggetto sta dove la tabella dice.
        String[] rows = text.substring(startxref).split("\n");
        for (int i = 1; i <= 7; i++) {
            int offset = Integer.parseInt(rows[2 + i].substring(0, 10));
            assertTrue(text.startsWith(i + " 0 obj", offset), "oggetto " + i);
        }
        assertTrue(text.contains("/MediaBox [0 0 200 100]"));
    }

    private static List<TableInfo> read(Connection c, DatabasePlugin plugin) throws Exception {
        List<TableInfo> out = new ArrayList<>();
        for (TableInfo t : plugin.schemaModel(c, null, null)) {
            if (t.table().kind() == MetaKind.TABLE) {
                out.add(plugin.tableInfo(c, t.table()));
            }
        }
        return out;
    }

    private static void run(Connection c, String script) throws Exception {
        try (Statement st = c.createStatement()) {
            for (var s : new SqlScriptSplitter(deer.client.sql.SqlFlavor.SQLITE).split(script)) {
                String sql = s.text().strip();
                if (!sql.isEmpty() && !sql.lines().allMatch(l -> l.strip().startsWith("--") || l.isBlank())) {
                    st.execute(sql);
                }
            }
        }
    }
}
