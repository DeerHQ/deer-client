package deer.client.driver.clickhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

/** L'URL e le istruzioni che il plugin ClickHouse scrive: non serve un server. */
class ClickHousePluginTest {
    private final ClickHousePlugin plugin = new ClickHousePlugin();
    private static final MetaNode EVENTI = new MetaNode(MetaKind.TABLE, "eventi", null, "analisi", null, null, "",
            false);

    private static ConnectionProfile profile(String host, int port, String database) {
        return new ConnectionProfile("1", "c", "clickhouse", host, port, database, "ada", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Test
    void laChiaveDiOrdinamentoNonGarantisceUnicita() {
        assertFalse(plugin.enforcesRowKeys());
    }

    @Test
    void lUrlUsaHttpSullaPorta8123EIlDatabaseDefault() {
        assertEquals("jdbc:clickhouse://db.local:8123/default", plugin.jdbcUrl(profile("db.local", 0, "")));
        assertEquals("jdbc:clickhouse://[::1]:8443/la%20mia", plugin.jdbcUrl(profile("::1", 8443, "la mia")));
        assertFalse(plugin.jdbcUrl(profile("db.local", 0, "")).contains("ada"));
        assertEquals("Deer Client", plugin.connectionProperties(profile("h", 0, ""), null).get("client_name"));
    }

    @Test
    void ilDriverSiScaricaComeJarAllConLaSuaImpronta() {
        var source = (DriverSource.Download) plugin.driverSource();
        assertEquals("com.clickhouse:clickhouse-jdbc:0.11.3:all", source.artifact().coordinates());
        assertEquals("com/clickhouse/clickhouse-jdbc/0.11.3/clickhouse-jdbc-0.11.3-all.jar", source.artifact().path());
        assertEquals("Apache License 2.0", source.artifact().license());
        assertEquals(13_767_454L, source.artifact().size());
        assertEquals("com.clickhouse.jdbc.Driver", source.driverClass());
    }

    @Test
    void identificatoriELetteraliHannoLEscapeABarraRovesciata() {
        assertEquals("`a\\`b`", plugin.quoteIdentifier("a`b"));
        assertEquals("`a\\\\b`", plugin.quoteIdentifier("a\\b"));
        assertEquals("'x'' OR 1=1 -- '", plugin.stringLiteral("x' OR 1=1 -- "));
        assertEquals("'x\\\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        assertThrows(IllegalArgumentException.class, () -> plugin.stringLiteral("a\0b"));
        assertEquals("SELECT * FROM `analisi`.`eventi` LIMIT 50", plugin.previewQuery(EVENTI, 50));
        assertTrue(plugin.flavor().backtickIdentifiers());
    }

    @Test
    void ddlPianoEOggettiSonoQuelliDiClickHouse() {
        assertEquals("SHOW CREATE TABLE `analisi`.`eventi`", plugin.showCreate(EVENTI).orElseThrow());
        var dict = new MetaNode(MetaKind.OTHER, "paesi", null, "analisi", null, null, "", false);
        assertEquals("SHOW CREATE DICTIONARY `analisi`.`paesi`", plugin.showCreate(dict).orElseThrow());
        assertEquals(List.of("EXPLAIN SELECT 1"), plugin.explain("SELECT 1;", true));
        assertTrue(plugin.isSystemSchema("system"));
        assertTrue(plugin.isSystemSchema("INFORMATION_SCHEMA"));
        assertFalse(plugin.isSystemSchema("analisi"));
        assertFalse(plugin.supportsSequences());
        assertTrue(plugin.mergeSql(EVENTI, List.of("id"), List.of("id"), List.of(":id")).startsWith("--"));
        assertEquals("USE `analisi`", plugin.setSchemaSql("analisi").orElseThrow());
    }

    @Test
    void leQuerySiFermanoPerQueryIdControllato() {
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("system.processes"));
        assertEquals("KILL QUERY WHERE query_id = '3f2a-11ee' ASYNC", plugin.cancelSessionSql("3f2a-11ee").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.cancelSessionSql("x' OR 1=1 --"));
        assertTrue(plugin.terminateSessionSql("abc").isEmpty());
        assertTrue(plugin.statsQuery().orElseThrow().contains("system.events"));
    }

    @Test
    void sslETimeoutUsanoLeProprietaDelDriver() {
        assertEquals(Map.of(), plugin.sslProperties(SslSettings.NONE));
        assertEquals(Map.of("ssl", "false"), plugin.sslProperties(new SslSettings(SslMode.DISABLE, "ca.pem", "", "")));
        assertEquals(Map.of("ssl", "true", "ssl_mode", "STRICT", "sslrootcert", "ca.pem", "sslcert", "c.pem",
                "ssl_key", "k.pem"), plugin.sslProperties(new SslSettings(SslMode.VERIFY_FULL, "ca.pem", "c.pem",
                "k.pem")));
        assertEquals("TRUST", plugin.sslProperties(new SslSettings(SslMode.REQUIRE, "", "", "")).get("ssl_mode"));
        assertEquals(Map.of("connection_timeout", "15000"), plugin.connectTimeoutProperties(15));
    }

    @Test
    void clickHouseSiRiconosceDaUrlNomiImmaginiEPorte() {
        assertTrue(plugin.acceptsUrl("jdbc:clickhouse://h:8123/db"));
        assertTrue(plugin.acceptsUrl("jdbc:ch:https://h:8443"));
        assertTrue(plugin.knownNames().containsAll(List.of("clickhouse", "clickhouse-com")));
        assertTrue(plugin.dockerImages().containsAll(List.of("clickhouse/clickhouse-server",
                "yandex/clickhouse-server")));
        assertEquals(List.of(8123, 8443), plugin.discoveryPorts());
        assertFalse(plugin.passwordExpired("HY000", 0, "x"));
    }

    @Test
    void ilPluginSiTrovaConServiceLoader() {
        assertTrue(ServiceLoader.load(DatabasePlugin.class).stream().anyMatch(p -> p.get().id().equals("clickhouse")));
    }

    private static ColumnDef col(String name, String type, int jdbc, int size, int scale, boolean nullable,
            String def, String comment, int ordinal) {
        return new ColumnDef(name, type, jdbc, size, scale, nullable, def, false, comment, ordinal);
    }

    @Test
    void ilCreateTableHaIlMotoreMergeTreeConLaChiavePrimariaComeOrdine() {
        ClickHousePlugin p = new ClickHousePlugin();
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "negozio", null, null, "", false);
        TableInfo info = new TableInfo(ordini, List.of(
                col("id", "UInt64", Types.BIGINT, 0, 0, false, null, "", 1),
                col("riga", "Int32", Types.INTEGER, 0, 0, false, null, "", 2),
                col("nota", "VARCHAR", Types.VARCHAR, 50, 0, true, "'nessuna'", "l'appunto", 3),
                col("prezzo", "Nullable(Decimal(10, 2))", Types.DECIMAL, 10, 2, true, null, "", 4)),
                List.of("id", "riga"),
                List.of(new ForeignKeyDef("ordini_clienti", List.of("id"), "negozio", "clienti", List.of("id"),
                        "NO ACTION", "NO ACTION")),
                List.of(new IndexDef("ordini_nota", true, List.of("nota"))), "gli ordini");

        assertEquals("""
                CREATE TABLE `negozio`.`ordini` (
                    `id` UInt64,
                    `riga` Int32,
                    `nota` Nullable(VARCHAR(50)) DEFAULT 'nessuna' COMMENT 'l''appunto',
                    `prezzo` Nullable(Decimal(10, 2))
                )
                ENGINE = MergeTree
                ORDER BY (`id`, `riga`)
                COMMENT 'gli ordini';
                """, p.createTableSql(info));
    }

    @Test
    void senzaChiavePrimariaLOrdineETuplaVuotaEConChiaveNullabileSiPermette() {
        ClickHousePlugin p = new ClickHousePlugin();
        MetaNode log = new MetaNode(MetaKind.TABLE, "log", null, null, null, null, "", false);
        String none = p.createTableSql(new TableInfo(log, List.of(col("testo", "String", Types.VARCHAR, 0, 0, false,
                null, "", 1)), List.of(), List.of(), List.of(), ""));
        assertEquals("CREATE TABLE `log` (\n    `testo` String\n)\nENGINE = MergeTree\nORDER BY tuple();\n", none);

        String nullable = p.createTableSql(new TableInfo(log, List.of(col("k", "Nullable(Int32)", Types.INTEGER, 0, 0,
                true, null, "", 1)), List.of("k"), List.of(), List.of(), ""));
        assertTrue(nullable.contains("ORDER BY (`k`)\nSETTINGS allow_nullable_key = 1;"), nullable);
        assertEquals("ALTER TABLE `log` ADD COLUMN `n` Nullable(Int32);", p.addColumnSql(log, col("n", "Int32",
                Types.INTEGER, 0, 0, true, null, "", 2)));
    }

    @Test
    void unaColonnaCheAmmetteNullHaIlTipoNullableDoveIlTipoLoPermette() {
        ClickHousePlugin p = new ClickHousePlugin();
        assertEquals("`a` LowCardinality(Nullable(String))", p.columnDefinition(col("a", "LowCardinality(String)",
                Types.VARCHAR, 0, 0, true, null, "", 1)));
        assertEquals("`b` Array(String)", p.columnDefinition(col("b", "Array(String)", Types.ARRAY, 0, 0, true,
                null, "", 2)));
        assertEquals("`c` Nullable(Int32)", p.columnDefinition(col("c", "Nullable(Int32)", Types.INTEGER, 0, 0, true,
                null, "", 3)));
        assertEquals("`d` Int32", p.columnDefinition(col("d", "Int32", Types.INTEGER, 0, 0, false, null, "", 4)));
    }

    @Test
    void iTipiPortabiliSonoQuelliNativiDiClickHouse() {
        ClickHousePlugin p = new ClickHousePlugin();
        assertEquals("Int32", p.portableColumnType(Types.INTEGER, 0, 0));
        assertEquals("Decimal(10, 2)", p.portableColumnType(Types.NUMERIC, 10, 2));
        assertEquals("String", p.portableColumnType(Types.CLOB, 0, 0));
        assertEquals("String", p.portableColumnType(Types.VARCHAR, 50, 0));
        assertEquals("DateTime64(3)", p.portableColumnType(Types.TIMESTAMP_WITH_TIMEZONE, 0, 0));
        assertEquals("DateTime64(6)", p.portableColumnType(Types.TIMESTAMP, 29, 6));
        assertEquals("Decimal(76, 38)", p.portableColumnType(Types.NUMERIC, 0, 0));
        assertEquals("Bool", p.portableColumnType(Types.BOOLEAN, 0, 0));
    }

    @Test
    void ilCancellettoCominciaUnCommento() {
        String script = "# don't run twice\nSELECT 1;\n#! it's a note\nSELECT 2;";
        assertEquals(2, new deer.client.sql.SqlScriptSplitter(plugin.flavor()).split(script).size());
    }

    @Test
    void iTriggerNonInterroganoUnCatalogoInesistente() throws Exception {
        assertTrue(plugin.triggersQuery().isEmpty());
        assertTrue(plugin.triggersOf(null, EVENTI).isEmpty());
    }
}
