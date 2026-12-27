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
