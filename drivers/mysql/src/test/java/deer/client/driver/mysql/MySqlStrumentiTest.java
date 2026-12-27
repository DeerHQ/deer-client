package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MySqlStrumentiTest {

    @Test
    void sslDiMysqlEDiMariadbHannoNomiDiversi() {
        var ssl = new SslSettings(SslMode.VERIFY_CA, "/ca.pem", "", "");
        assertEquals(Map.of("sslMode", "VERIFY_CA", "trustCertificateKeyStoreUrl", Path.of("/ca.pem").toUri().toString()),
                new MySqlPlugin().sslProperties(ssl));
        assertEquals(Map.of("sslMode", "verify-ca", "serverSslCert", "/ca.pem"), new MariaDbPlugin().sslProperties(ssl));
        assertEquals(Map.of("sslMode", "VERIFY_IDENTITY"), new MySqlPlugin().sslProperties(new SslSettings(
                SslMode.VERIFY_FULL, "", "", "")));
        assertEquals(Map.of(), new MariaDbPlugin().sslProperties(SslSettings.NONE));
    }

    @Test
    void soloConnectorJDiMysqlPassaDalProxyDaSe() {
        assertEquals(Map.of("socksProxyHost", "p", "socksProxyPort", "1080"), new MySqlPlugin().socksProperties("p",
                1080));
        assertEquals(Map.of(), new MariaDbPlugin().socksProperties("p", 1080));
    }

    @Test
    void lockEStatistiche() {
        assertTrue(new MySqlPlugin().locksQuery().orElseThrow().contains("performance_schema.data_locks"));
        assertTrue(new MariaDbPlugin().locksQuery().orElseThrow().contains("INNODB_LOCKS"));
        assertTrue(new MySqlPlugin().statsQuery().orElseThrow().contains("performance_schema.global_status"));
        assertTrue(new MariaDbPlugin().statsQuery().orElseThrow().contains("information_schema.GLOBAL_STATUS"));
    }

    @Test
    void mysqldumpConLaPasswordInMysqlPwd() {
        var dump = new MySqlPlugin().backupTool().orElseThrow();
        assertEquals("mysqldump", dump.program());
        assertEquals("MYSQL_PWD", dump.passwordVariable());
        assertTrue(dump.arguments().stream().noneMatch(a -> a.startsWith("--password") || a.startsWith("-p")));
        int end = dump.arguments().indexOf("--");
        assertEquals(dump.arguments().size() - 2, end, "il nome del database viene dopo «--»");
        assertEquals("{database}", dump.arguments().getLast());
        assertEquals(List.of("mysqldump"), dump.names());
        assertEquals(List.of("mysql"), new MySqlPlugin().restoreTool().orElseThrow().names());
    }

    /** MariaDB 11 installa solo i nomi nuovi; prima c'erano quelli di MySQL. */
    @Test
    void gliStrumentiDiMariaDbHannoUnNomeNuovoEUnoStorico() {
        var mariaDb = new MariaDbPlugin();
        var dump = mariaDb.backupTool().orElseThrow();
        assertEquals(List.of("mariadb-dump", "mysqldump"), dump.names());
        assertEquals(List.of("mariadb", "mysql"), mariaDb.restoreTool().orElseThrow().names());
        assertEquals(new MySqlPlugin().backupTool().orElseThrow().arguments(), dump.arguments());
        assertEquals("MYSQL_PWD", dump.passwordVariable());
    }

    /** Il client di MariaDB senza questa opzione dice «riuscito» anche dopo un errore. */
    @Test
    void ilRipristinoSiFermaAlPrimoErrore() {
        for (var plugin : List.of(new MariaDbPlugin(), new MySqlPlugin())) {
            assertTrue(plugin.restoreTool().orElseThrow().arguments().contains("--loose-abort-source-on-error"),
                    plugin.id());
        }
    }

    @Test
    void iTipiPerLaCopia() {
        assertEquals("DATETIME(6)", new MySqlPlugin().portableColumnType(Types.TIMESTAMP, 0, 0));
        assertEquals("LONGTEXT", new MySqlPlugin().portableColumnType(Types.CLOB, 0, 0));
        assertEquals("DECIMAL(65,30)", new MySqlPlugin().portableColumnType(Types.NUMERIC, 0, 0));
        assertEquals("DECIMAL(45,20)", new MariaDbPlugin().portableColumnType(Types.DECIMAL, 45, 20));
    }

    @Test
    void ilTempoDAperturaArrivaAiDueDriverInMillisecondi() {
        assertEquals(Map.of("connectTimeout", "7000"), new MySqlPlugin().connectTimeoutProperties(7));
        assertEquals(Map.of("connectTimeout", "7000"), new MariaDbPlugin().connectTimeoutProperties(7));
    }

    /** Senza precisione il server non tiene decimali e arrotonda: la dice il tipo intero, o la lunghezza. */
    @Test
    void iDecimaliDiSecondoDiUnaColonna() {
        assertEquals(0, new MySqlPlugin().fractionDigits(column("DATETIME", Types.TIMESTAMP, 19, 0)));
        assertEquals(6, new MySqlPlugin().fractionDigits(column("DATETIME", Types.TIMESTAMP, 26, 0)));
        assertEquals(0, new MySqlPlugin().fractionDigits(column("datetime", Types.TIMESTAMP, 0, 0)));
        assertEquals(3, new MySqlPlugin().fractionDigits(column("datetime(3)", Types.TIMESTAMP, 0, 0)));
        assertEquals(3, new MySqlPlugin().fractionDigits(column("TIME", Types.TIME, 12, 0)));
        assertEquals(0, new MariaDbPlugin().fractionDigits(column("TIME", Types.TIME, 10, 0)));
    }

    private static ColumnDef column(String typeName, int type, int size, int scale) {
        return new ColumnDef("v", typeName, type, size, scale, true, null, false, "", 1);
    }
}
