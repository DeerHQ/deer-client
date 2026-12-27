package deer.client.driver.snowflake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

/** L'URL e le istruzioni che il plugin Snowflake scrive: non serve un account. */
class SnowflakePluginTest {
    private final SnowflakePlugin plugin = new SnowflakePlugin();

    private static ConnectionProfile profile(String host, String database) {
        return new ConnectionProfile("1", "s", "snowflake", host, 0, database, "ada", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Test
    void unAccountDiventaIlServerDiSnowflake() {
        assertEquals("jdbc:snowflake://xy12345.eu-west-1.snowflakecomputing.com:443/?db=VENDITE&schema=PUBLIC",
                plugin.jdbcUrl(profile("xy12345.eu-west-1.snowflakecomputing.com", "VENDITE/PUBLIC")));
        assertEquals("jdbc:snowflake://myorg-myaccount.snowflakecomputing.com:443/",
                plugin.jdbcUrl(profile("myorg-myaccount", "")));
        assertEquals("jdbc:snowflake://a.snowflakecomputing.com:443/?db=il%20db",
                plugin.jdbcUrl(profile("a", "il db")));
        assertFalse(plugin.jdbcUrl(profile("a", "x")).contains("ada"));
        assertEquals("JSON", plugin.connectionProperties(profile("a", ""), null).get("JDBC_QUERY_RESULT_FORMAT"));
    }

    @Test
    void ilDriverSiScaricaConLaSuaImpronta() {
        var source = (DriverSource.Download) plugin.driverSource();
        assertEquals("net.snowflake:snowflake-jdbc:4.4.2", source.artifact().coordinates());
        assertEquals("Apache License 2.0", source.artifact().license());
        assertEquals("net.snowflake.client.api.driver.SnowflakeDriver", source.driverClass());
    }

    @Test
    void iLetteraliRaddoppianoApiciEBarreRovesciate() {
        assertEquals("'x\\\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        assertThrows(IllegalArgumentException.class, () -> plugin.stringLiteral("a\0b"));
        assertTrue(plugin.flavor().dollarQuotes());
    }

    @Test
    void ddlPianoESessioniSonoQuelliDiSnowflake() {
        var t = new MetaNode(MetaKind.TABLE, "ORDINI", "VENDITE", "PUBLIC", null, null, "", false);
        assertEquals("SELECT * FROM \"VENDITE\".\"PUBLIC\".\"ORDINI\" LIMIT 5", plugin.previewQuery(t, 5));
        assertEquals("SELECT GET_DDL('TABLE', '\"VENDITE\".\"PUBLIC\".\"ORDINI\"')", plugin.ddlQuery(t).orElseThrow());
        assertEquals(List.of("EXPLAIN USING TEXT SELECT 1"), plugin.explain("SELECT 1;", true));
        assertTrue(plugin.isSystemSchema("information_schema"));
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("QUERY_HISTORY"));
        assertEquals("SELECT SYSTEM$CANCEL_QUERY('01b2c3d4-0000-1234-0000-0001a2b3c4d5')",
                plugin.cancelSessionSql("01b2c3d4-0000-1234-0000-0001a2b3c4d5").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.cancelSessionSql("x') --"));
        assertEquals("USE SCHEMA \"PUBLIC\"", plugin.setSchemaSql("PUBLIC").orElseThrow());
    }

    @Test
    void tlsSempreETimeoutDiAccesso() {
        assertEquals(Map.of(), plugin.sslProperties(new SslSettings(SslMode.VERIFY_FULL, "ca.pem", "", "")));
        assertEquals(Map.of("loginTimeout", "20"), plugin.connectTimeoutProperties(20));
    }

    @Test
    void snowflakeSiRiconosceDaUrlENomiMaNonSiCercaInLocale() {
        assertTrue(plugin.acceptsUrl("jdbc:snowflake://a.snowflakecomputing.com"));
        assertTrue(plugin.knownNames().contains("snowflake"));
        assertTrue(plugin.discoveryPorts().isEmpty());
        assertTrue(plugin.dockerImages().isEmpty());
    }

    @Test
    void ilPluginSiTrovaConServiceLoader() {
        assertTrue(ServiceLoader.load(DatabasePlugin.class).stream().anyMatch(p -> p.get().id().equals("snowflake")));
    }
}
