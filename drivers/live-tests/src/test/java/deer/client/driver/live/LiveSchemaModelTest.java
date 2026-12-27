package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.testing.PluginConformanceTest.Capability;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Il modello dello schema che il plugin legge in blocco è lo stesso che si
 * legge una tabella alla volta: stesse colonne, stesse chiavi primarie
 * nello stesso ordine, stesse chiavi esterne con nomi, colonne, tabella
 * riferita e regole. Le tabelle hanno chiavi composte in ordine diverso dalle
 * colonne, due chiavi esterne verso la stessa tabella, regole diverse e una
 * tabella senza chiave.
 */
@Tag(LiveEngine.TAG)
class LiveSchemaModelTest {
    private static final List<String> TABLES = List.of("dcm_e", "dcm_c", "dcm_d", "dcm_b", "dcm_a");

    private static final List<String> SCENARIO = List.of(
            "CREATE TABLE dcm_a (id INTEGER PRIMARY KEY, nome VARCHAR(50))",
            "CREATE TABLE dcm_b (codice VARCHAR(20) NOT NULL, variante INTEGER NOT NULL, prezzo NUMERIC(10,2),"
                    + " PRIMARY KEY (variante, codice))",
            "CREATE TABLE dcm_c (id INTEGER PRIMARY KEY, a_id INTEGER, a2_id INTEGER, codice VARCHAR(20),"
                    + " variante INTEGER,"
                    + " CONSTRAINT dcm_c_b FOREIGN KEY (variante, codice) REFERENCES dcm_b (variante, codice),"
                    + " CONSTRAINT dcm_c_a2 FOREIGN KEY (a2_id) REFERENCES dcm_a (id),"
                    + " CONSTRAINT dcm_c_a FOREIGN KEY (a_id) REFERENCES dcm_a (id) ON DELETE CASCADE)",
            "CREATE TABLE dcm_d (id INTEGER, nome VARCHAR(10))",
            "CREATE TABLE dcm_e (id INTEGER PRIMARY KEY, c_id INTEGER,"
                    + " CONSTRAINT dcm_e_c FOREIGN KEY (c_id) REFERENCES dcm_c (id) ON DELETE SET NULL)");

    @Test
    void ilModelloLettoInBloccoEUgualeAQuelloLettoPerTabella() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.has(Capability.FOREIGN_KEYS), "il motore non ha chiavi esterne");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            drop(s);
            try {
                for (String sql : SCENARIO) {
                    s.execute(sql, ExecutionOptions.DEFAULT).join();
                }
                String catalog = engine.catalog();
                String schema = engine.schema();
                List<TableInfo> bulk = ours(s.metadata().schemaModel(catalog, schema).join());
                assertEquals(5, bulk.size(), bulk.toString());

                // Una tabella alla volta con le chiamate JDBC, come il modello prima della lettura in blocco.
                List<TableInfo> byTable = ours(s.metadata()
                        .read(c -> JdbcMetadata.schemaModel(c, catalog, schema, false)).join());
                // Una tabella alla volta con il plugin, che toglie ciò che il motore aggiunge da sé.
                List<TableInfo> byPlugin = new ArrayList<>();
                for (TableInfo t : bulk) {
                    byPlugin.add(s.metadata().tableInfo(t.table()).join());
                }
                int foreignKeys = 0;
                for (int i = 0; i < bulk.size(); i++) {
                    TableInfo b = bulk.get(i);
                    String name = b.table().name();
                    TableInfo p = byPlugin.get(i);
                    assertEquals(names(p.columns()), names(b.columns()), "colonne di " + name);
                    assertEquals(p.primaryKey(), b.primaryKey(), "chiave primaria di " + name);
                    assertSameForeignKeys(p.foreignKeys(), b.foreignKeys(), "chiavi esterne di " + name);
                    TableInfo j = byTable.get(i);
                    assertEquals(name, j.table().name());
                    assertSameForeignKeys(engine.pluginRules(j.foreignKeys()), b.foreignKeys(),
                            "chiavi esterne di " + name + " (JDBC)");
                    if (!b.primaryKey().isEmpty()) {
                        assertEquals(j.primaryKey(), b.primaryKey(), "chiave primaria di " + name + " (JDBC)");
                    }
                    foreignKeys += b.foreignKeys().size();
                }
                assertEquals(4, foreignKeys);
                TableInfo c = find(bulk, "dcm_c");
                ForeignKeyDef composite = c.foreignKeys().stream().filter(f -> f.columns().size() == 2).findFirst()
                        .orElseThrow();
                assertEquals(List.of("variante", "codice"), lower(composite.columns()));
                assertEquals(List.of("variante", "codice"), lower(composite.refColumns()));
                assertEquals(List.of("variante", "codice"), lower(find(bulk, "dcm_b").primaryKey()));
                assertEquals("CASCADE", c.foreignKeys().stream().filter(f -> f.name().equalsIgnoreCase("dcm_c_a"))
                        .findFirst().orElseThrow().onDelete());
                assertEquals("SET NULL", find(bulk, "dcm_e").foreignKeys().getFirst().onDelete());
                assertEquals(List.of(), find(bulk, "dcm_d").primaryKey());
                assertFalse(find(bulk, "dcm_d").columns().isEmpty());
            } finally {
                drop(s);
            }
        }
    }

    /**
     * La lettura in blocco c'è davvero: il plugin non chiede al driver le
     * chiavi di una tabella per volta. Senza questo controllo un errore nelle
     * query del catalogo passerebbe inosservato, perché il plugin ripiega da
     * sé sulla lettura per tabella e il risultato resta giusto.
     */
    @Test
    void ilModelloNonChiedeLeChiaviUnaTabellaAllaVolta() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.readsKeysBySchema(), "su questo motore le chiavi si leggono per tabella");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            drop(s);
            try {
                for (String sql : SCENARIO) {
                    s.execute(sql, ExecutionOptions.DEFAULT).join();
                }
                DatabasePlugin plugin = s.plugin();
                AtomicInteger byTable = new AtomicInteger();
                List<TableInfo> model = s.metadata().read(c -> plugin.schemaModel(counting(c, byTable),
                        engine.catalog(), engine.schema())).join();
                assertEquals(5, ours(model).size());
                assertEquals(0, byTable.get(), "chiamate JDBC per le chiavi di una tabella sola");
            } finally {
                drop(s);
            }
        }
    }

    /** Chi completa vuole i nomi subito: arrivano prima delle colonne, e sono le tabelle del modello. */
    @Test
    void iNomiArrivanoPrimaDelleColonne() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.has(Capability.FOREIGN_KEYS), "la prova usa le tabelle con chiavi esterne");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            drop(s);
            try {
                for (String sql : SCENARIO) {
                    s.execute(sql, ExecutionOptions.DEFAULT).join();
                }
                DatabasePlugin plugin = s.plugin();
                List<MetaNode> names = new ArrayList<>();
                AtomicInteger columnReads = new AtomicInteger();
                AtomicInteger beforeNames = new AtomicInteger(-1);
                List<TableInfo> model = s.metadata().read(c -> plugin.schemaModelWithViews(
                        counting(c, "getColumns", columnReads), engine.catalog(), engine.schema(), t -> {
                            beforeNames.compareAndSet(-1, columnReads.get());
                            names.addAll(t);
                        })).join();
                assertEquals(model.stream().map(TableInfo::table).toList(), names);
                assertEquals(0, beforeNames.get(), "colonne lette prima dei nomi");
            } finally {
                drop(s);
            }
        }
    }

    /** Chi sa solo il nome riceve il tipo che la tabella o la vista ha nel modello. */
    @Test
    void unaVistaTrovataPerNomeHaIlSuoTipo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.has(Capability.FOREIGN_KEYS), "la prova usa le tabelle con chiavi esterne");
        boolean materialized = List.of("postgresql", "cockroachdb").contains(engine.id());
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            drop(s);
            try {
                s.execute(SCENARIO.getFirst(), ExecutionOptions.DEFAULT).join();
                s.execute("CREATE VIEW dcm_v AS SELECT id, nome FROM dcm_a", ExecutionOptions.DEFAULT).join();
                if (materialized) {
                    s.execute("CREATE MATERIALIZED VIEW dcm_w AS SELECT id FROM dcm_a", ExecutionOptions.DEFAULT)
                            .join();
                }
                List<TableInfo> model = ours(s.metadata()
                        .schemaModelWithViews(engine.catalog(), engine.schema(), names -> { }).join());
                assertEquals(materialized ? List.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW)
                        : List.of(MetaKind.TABLE, MetaKind.VIEW), model.stream().map(t -> t.table().kind()).toList());
                for (TableInfo t : model) {
                    TableInfo found = s.metadata().tableOrViewInfo(new MetaNode(MetaKind.TABLE, t.table().name(),
                            engine.catalog(), engine.schema(), null, null, "", false)).join();
                    assertEquals(t.table().kind(), found.table().kind(), t.table().name());
                    assertEquals(names(t.columns()), names(found.columns()), t.table().name());
                }
            } finally {
                drop(s);
            }
        }
    }

    /** La connessione, contando le chiamate a getPrimaryKeys e getImportedKeys con una tabella nominata. */
    private static Connection counting(Connection real, AtomicInteger byTable) {
        return counting(real, (method, args) -> (method.equals("getPrimaryKeys") || method.equals("getImportedKeys"))
                && args[2] != null, byTable);
    }

    /** La connessione, contando le chiamate a un metodo di {@link DatabaseMetaData}. */
    static Connection counting(Connection real, String counted, AtomicInteger calls) {
        return counting(real, (method, args) -> method.equals(counted), calls);
    }

    private static Connection counting(Connection real, BiPredicate<String, Object[]> counted, AtomicInteger calls) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    Object result = invoke(real, method, args);
                    if (!method.getName().equals("getMetaData")) {
                        return result;
                    }
                    return Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                            new Class<?>[] {DatabaseMetaData.class}, (p, m, a) -> {
                                if (counted.test(m.getName(), a)) {
                                    calls.incrementAndGet();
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

    /**
     * Le stesse chiavi esterne, una per una, e nello stesso ordine di tabella
     * riferita. Tra due chiavi verso la stessa tabella i driver non promettono
     * un ordine (quello di SQL Server cambia da uno schema all'altro), quindi
     * lì non si confronta.
     */
    private static void assertSameForeignKeys(List<ForeignKeyDef> expected, List<ForeignKeyDef> actual, String what) {
        assertEquals(byName(expected), byName(actual), what);
        assertEquals(expected.stream().map(ForeignKeyDef::refTable).toList(),
                actual.stream().map(ForeignKeyDef::refTable).toList(), what + ", ordine");
    }

    private static List<ForeignKeyDef> byName(List<ForeignKeyDef> keys) {
        return keys.stream().sorted(java.util.Comparator.comparing(ForeignKeyDef::name)).toList();
    }

    /** Le tabelle della prova, in ordine di nome: nello schema possono essercene altre. */
    private static List<TableInfo> ours(List<TableInfo> model) {
        return model.stream().filter(t -> t.table().name().toLowerCase(Locale.ROOT).startsWith("dcm_"))
                .sorted((a, b) -> a.table().name().compareToIgnoreCase(b.table().name())).toList();
    }

    private static TableInfo find(List<TableInfo> model, String name) {
        return model.stream().filter(t -> t.table().name().equalsIgnoreCase(name)).findFirst().orElseThrow();
    }

    private static List<String> names(List<ColumnDef> columns) {
        return columns.stream().map(ColumnDef::name).toList();
    }

    private static List<String> lower(List<String> names) {
        return names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList();
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP MATERIALIZED VIEW dcm_w");
        LiveEngine.attempt(s, "DROP VIEW dcm_v");
        for (String table : TABLES) {
            LiveEngine.attempt(s, "DROP TABLE " + table);
        }
    }
}
