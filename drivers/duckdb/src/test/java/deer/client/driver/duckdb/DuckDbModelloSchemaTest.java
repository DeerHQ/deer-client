package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Types;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il modello dello schema di DuckDB legge le chiavi di tutto lo schema con
 * una chiamata JDBC per schema, perché il driver accetta una tabella
 * {@code null}, e il risultato è quello che il driver dà una tabella
 * alla volta.
 */
class DuckDbModelloSchemaTest {
    // DuckDB non ha regole sulle chiavi esterne (né CASCADE né SET NULL), né chiavi verso un altro schema.
    private static final List<String> SCENARIO = List.of(
            "CREATE SCHEMA altro",
            "CREATE TABLE altro.r (x INTEGER PRIMARY KEY)",
            "CREATE TABLE altro.s (y INTEGER, r_x INTEGER REFERENCES altro.r (x))",
            "CREATE TABLE a (id INTEGER PRIMARY KEY, nome VARCHAR(50))",
            "CREATE TABLE b (codice VARCHAR(20) NOT NULL, variante INTEGER NOT NULL, prezzo NUMERIC(10,2),"
                    + " PRIMARY KEY (variante, codice))",
            "CREATE TABLE u (id INTEGER UNIQUE, z INTEGER)",
            "CREATE TABLE c (id INTEGER PRIMARY KEY, a_id INTEGER, a2_id INTEGER, codice VARCHAR(20),"
                    + " variante INTEGER, u_id INTEGER,"
                    + " FOREIGN KEY (variante, codice) REFERENCES b (variante, codice),"
                    + " FOREIGN KEY (a2_id) REFERENCES a (id),"
                    + " FOREIGN KEY (a_id) REFERENCES a (id),"
                    + " FOREIGN KEY (u_id) REFERENCES u (id))",
            "CREATE TABLE d (id INTEGER, nome VARCHAR(10))",
            "CREATE TABLE e (id INTEGER PRIMARY KEY, c_id INTEGER REFERENCES c (id))");

    private static DatabaseSession open(Path dir) throws Exception {
        var profile = new ConnectionProfile("id-m", "prova", "duckdb", "", 0, dir.resolve("m.duckdb").toString(),
                "utente", "", Map.of(), Environment.DEV, "", false, true, false);
        return new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir)).open(profile, null);
    }

    /** Il driver dà la formula come valore predefinito: solo il catalogo dice che la colonna non si scrive. */
    @Test
    void unaColonnaCalcolataNonEUnValorePredefinito(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            for (String sql : List.of("CREATE SCHEMA altro", "CREATE TABLE altro.cifre (doppio INTEGER DEFAULT 7)",
                    "CREATE TABLE cifre (id INTEGER PRIMARY KEY, qta INTEGER DEFAULT 3, "
                            + "doppio INTEGER GENERATED ALWAYS AS (qta * 2))", "CREATE VIEW v AS SELECT * FROM cifre")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            MetaNode node = new MetaNode(MetaKind.TABLE, "cifre", null, "main", null, null, "", false);
            TableInfo one = s.metadata().tableInfo(node).join();
            TableInfo model = s.metadata().schemaModel(null, "main").join().getFirst();
            for (TableInfo t : List.of(one, model)) {
                assertEquals(List.of(false, false, true), t.columns().stream().map(ColumnDef::generated).toList());
                assertEquals("CAST((qta * 2) AS INTEGER)", t.columns().get(2).defaultValue());
            }
            assertEquals(List.of(false), s.metadata().schemaModel(null, "altro").join().getFirst().columns().stream()
                    .map(ColumnDef::generated).toList(), "un'omonima in un altro schema");

            MetaNode copy = new MetaNode(MetaKind.TABLE, "copia", null, "main", null, null, "", false);
            s.execute(s.plugin().createTableSql(new TableInfo(copy, one.columns(), one.primaryKey(), List.of(),
                    List.of(), "")).strip().replaceAll(";$", ""), ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO copia (id, qta) VALUES (42, 6)", ExecutionOptions.DEFAULT).join();
            assertEquals(12, s.metadata().read(c -> {
                try (var st = c.createStatement(); var rs = st.executeQuery("SELECT doppio FROM copia")) {
                    rs.next();
                    return rs.getInt(1);
                }
            }).join());
        }
    }

    private static List<List<Object>> comments(DatabaseSession s, String schema) throws Exception {
        return s.metadata().read(c -> {
            List<List<Object>> out = new java.util.ArrayList<>();
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT table_name, '', comment FROM "
                    + "duckdb_tables() WHERE schema_name = '" + schema + "' UNION ALL SELECT table_name, column_name, "
                    + "comment FROM duckdb_columns() WHERE schema_name = '" + schema + "' UNION ALL SELECT table_name, "
                    + "index_name, comment FROM duckdb_indexes() WHERE schema_name = '" + schema + "' ORDER BY ALL")) {
                while (rs.next()) {
                    out.add(java.util.Arrays.asList(rs.getString(1), rs.getString(2), rs.getString(3)));
                }
            }
            return out;
        }).join();
    }

    /** Il testo che DuckDB dà di una tabella non ha i commenti: il DDL li aggiunge. */
    @Test
    void ilDdlRicreaAncheICommenti(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.execute("CREATE SCHEMA altro", ExecutionOptions.DEFAULT).join();
            for (String schema : List.of("main", "altro")) {
                String t = schema + ".\"Le sedi\"";
                for (String sql : List.of("CREATE TABLE " + t + " (id INTEGER PRIMARY KEY, nome VARCHAR, \"q ta\" INT)",
                        "CREATE INDEX i ON " + t + " (nome)", "COMMENT ON TABLE " + t + " IS 'L''elenco; delle sedi'",
                        "COMMENT ON COLUMN " + t + ".\"q ta\" IS 'Quante\nne restano'",
                        "COMMENT ON INDEX " + schema + ".i IS 'Per nome'")) {
                    s.execute(sql, ExecutionOptions.DEFAULT).join();
                }
                List<List<Object>> before = comments(s, schema);
                assertEquals(3, before.stream().filter(r -> r.get(2) != null).count(), before.toString());
                String ddl = s.metadata().ddl(new MetaNode(MetaKind.TABLE, "Le sedi", null, schema, null, null, "",
                        false)).join();
                s.execute("DROP TABLE " + t, ExecutionOptions.DEFAULT.confirm()).join();
                for (String sql : deer.client.engine.ScriptRunner.statements(ddl, s.plugin().flavor())) {
                    s.execute(sql, ExecutionOptions.DEFAULT).join();
                }
                assertEquals(before, comments(s, schema), ddl);
            }
        }
    }

    /** Un'omonima nello schema corrente non è il padre: la chiave resta nello schema della sua tabella. */
    @Test
    void laChiaveEsternaSenzaSchemaPuntaAlloSchemaDellaTabella(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            for (String sql : List.of("CREATE SCHEMA altro", "CREATE TABLE altro.r (x INTEGER PRIMARY KEY)",
                    "CREATE TABLE r (x INTEGER PRIMARY KEY)", "INSERT INTO altro.r VALUES (2)",
                    "CREATE TABLE altro.s (y INTEGER, r_x INTEGER REFERENCES altro.r (x))")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            TableInfo read = s.metadata().schemaModel(null, "altro").join().stream()
                    .filter(t -> t.table().name().equals("s")).findFirst().orElseThrow();
            MetaNode copy = new MetaNode(MetaKind.TABLE, "copia", null, "altro", null, null, "", false);
            ForeignKeyDef key = new ForeignKeyDef("", List.of("r_x"), null, "r", List.of("x"), "NO ACTION",
                    "NO ACTION");
            String ddl = s.plugin().createTableSql(new TableInfo(copy, read.columns(), List.of(), List.of(key),
                    List.of(), ""));
            s.execute(ddl.strip().replaceAll(";$", ""), ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO altro.copia VALUES (1, 2)", ExecutionOptions.DEFAULT).join();
        }
    }

    /** Le azioni annunciate come rifiutate sono quelle che DuckDB rifiuta davvero, in cancellazione e in modifica. */
    @Test
    void leAzioniRifiutateSonoQuelleAnnunciate(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.execute("CREATE TABLE padre (x INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            List<ColumnDef> columns = List.of(new ColumnDef("x", "INTEGER", Types.INTEGER, 0, 0, true, "1", false, "", 1));
            int n = 0;
            for (String rule : List.of("NO ACTION", "RESTRICT", "CASCADE", "SET NULL", "SET DEFAULT")) {
                for (boolean delete : List.of(true, false)) {
                    MetaNode child = new MetaNode(MetaKind.TABLE, "figlio" + n++, null, "main", null, null, "", false);
                    TableInfo table = new TableInfo(child, columns, List.of(), List.of(new ForeignKeyDef("fk",
                            List.of("x"), null, "padre", List.of("x"), delete ? "NO ACTION" : rule,
                            delete ? rule : "NO ACTION")), List.of(), "");
                    boolean created;
                    try {
                        s.execute(s.plugin().createTableSql(table).strip().replaceAll(";$", ""),
                                ExecutionOptions.DEFAULT).join();
                        created = true;
                    } catch (CompletionException e) {
                        created = false;
                    }
                    assertEquals(created, s.plugin().rejectedIn(table).isEmpty(), rule + (delete ? " delete" : " update"));
                }
            }
        }
    }

    @Test
    void leChiaviInBloccoSonoQuelleLetteUnaTabellaAllaVolta(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            for (String sql : SCENARIO) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            AtomicInteger byTable = new AtomicInteger();
            List<TableInfo> bulk = s.metadata().read(c -> s.plugin().schemaModel(counting(c, byTable), null,
                    "main")).join();
            List<TableInfo> before = s.metadata().read(c -> JdbcMetadata.schemaModel(c, null, "main", false))
                    .join();
            assertSame(before, bulk);
            assertEquals(0, byTable.get(), "chiamate JDBC per le chiavi di una tabella sola");
            TableInfo c = bulk.stream().filter(t -> t.table().name().equals("c")).findFirst().orElseThrow();
            assertEquals(4, c.foreignKeys().size());
            assertEquals(List.of("variante", "codice"),
                    bulk.stream().filter(t -> t.table().name().equals("b")).findFirst().orElseThrow().primaryKey());

            List<TableInfo> other = s.metadata().read(c2 -> s.plugin().schemaModel(counting(c2, byTable), null,
                    "altro")).join();
            assertSame(s.metadata().read(c2 -> JdbcMetadata.schemaModel(c2, null, "altro", false)).join(), other);
            assertEquals(0, byTable.get());
        }
    }

    /**
     * Gli stessi modelli. Tra due chiavi esterne verso la stessa tabella il
     * driver non promette un ordine: lì si confrontano per nome.
     */
    private static void assertSame(List<TableInfo> expected, List<TableInfo> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            TableInfo e = expected.get(i);
            TableInfo a = actual.get(i);
            String what = e.table().name();
            assertEquals(e.table(), a.table(), what);
            assertEquals(e.columns(), a.columns(), what);
            assertEquals(e.primaryKey(), a.primaryKey(), what);
            assertEquals(byName(e.foreignKeys()), byName(a.foreignKeys()), what);
            assertEquals(e.foreignKeys().stream().map(f -> f.refSchema() + "." + f.refTable()).toList(),
                    a.foreignKeys().stream().map(f -> f.refSchema() + "." + f.refTable()).toList(), what);
        }
    }

    private static List<ForeignKeyDef> byName(List<ForeignKeyDef> keys) {
        return keys.stream().sorted(Comparator.comparing(ForeignKeyDef::name)).toList();
    }

    /** La connessione, contando le chiamate a getPrimaryKeys e getImportedKeys con una tabella nominata. */
    private static Connection counting(Connection real, AtomicInteger byTable) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    Object result = invoke(real, method, args);
                    if (!method.getName().equals("getMetaData")) {
                        return result;
                    }
                    return Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                            new Class<?>[] {DatabaseMetaData.class}, (p, m, a) -> {
                                boolean keys = m.getName().equals("getPrimaryKeys")
                                        || m.getName().equals("getImportedKeys");
                                if (keys && a[2] != null) {
                                    byTable.incrementAndGet();
                                }
                                return invoke(result, m, a);
                            });
                });
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
