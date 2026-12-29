package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PostgresStrumentiTest {
    private final PostgresPlugin plugin = new PostgresPlugin();

    @Test
    void leImpostazioniSslDiventanoLeProprietaDiPgjdbc() {
        assertEquals(Map.of(), plugin.sslProperties(SslSettings.NONE));
        assertEquals(Map.of("sslmode", "verify-full", "sslrootcert", "/ca.pem", "sslcert", "/c.pem", "sslkey", "/c.key"),
                plugin.sslProperties(new SslSettings(SslMode.VERIFY_FULL, "/ca.pem", "/c.pem", "/c.key")));
        assertEquals(Map.of("sslmode", "disable"), plugin.sslProperties(new SslSettings(SslMode.DISABLE, "/ca.pem",
                "", "")));
        assertEquals(Map.of("sslmode", "require"), plugin.sslProperties(new SslSettings(SslMode.REQUIRE, "", "", "")));
    }

    @Test
    void lockEStatisticheLeggonoLeVisteDiSistema() {
        String locks = plugin.locksQuery().orElseThrow();
        assertTrue(locks.contains("pg_locks") && locks.contains("pg_stat_activity"), locks);
        String stats = plugin.statsQuery().orElseThrow();
        assertTrue(stats.contains("pg_stat_database") && stats.contains("xact_commit"), stats);
        assertEquals("SELECT 1", plugin.keepAliveQuery());
    }

    @Test
    void backupERipristinoUsanoPgDumpEPsqlConLaPasswordNellAmbiente() {
        var dump = plugin.backupTool().orElseThrow();
        assertEquals("pg_dump", dump.program());
        assertEquals("PGPASSWORD", dump.passwordVariable());
        assertTrue(dump.arguments().contains("--no-password"));
        assertTrue(dump.arguments().stream().noneMatch(a -> a.toLowerCase().contains("password=")));
        assertTrue(dump.arguments().contains("--dbname={database}"), "il database è un'opzione, non un argomento");
        assertTrue(dump.arguments().stream().noneMatch(a -> a.startsWith("{")), dump.arguments().toString());
        var restore = plugin.restoreTool().orElseThrow();
        assertEquals("psql", restore.program());
        assertEquals(List.of("--no-psqlrc", "--host={host}", "--port={port}", "--username={user}",
                "--no-password", "--set=ON_ERROR_STOP=1", "--file={file}", "--dbname={database}"),
                restore.arguments());
    }

    @Test
    void iTipiPerLaCopiaSonoQuelliDiPostgres() {
        assertEquals("TEXT", plugin.portableColumnType(Types.LONGVARCHAR, 0, 0));
        assertEquals("BYTEA", plugin.portableColumnType(Types.BLOB, 0, 0));
        assertEquals("VARCHAR(40)", plugin.portableColumnType(Types.VARCHAR, 40, 0));
        assertEquals("DECIMAL(10,2)", plugin.portableColumnType(Types.NUMERIC, 10, 2));
        assertEquals("NUMERIC", plugin.portableColumnType(Types.NUMERIC, 0, 0));
        assertEquals("DECIMAL(45,20)", plugin.portableColumnType(Types.NUMERIC, 45, 20));
    }

    /** {@code timestamp(0)} ha scala zero, uno senza precisione sei. */
    @Test
    void iDecimaliDiSecondoDiUnaColonna() {
        assertEquals(0, plugin.fractionDigits(column("timestamptz", Types.TIMESTAMP, 28, 0)));
        assertEquals(6, plugin.fractionDigits(column("timestamp", Types.TIMESTAMP, 29, 6)));
    }

    private static ColumnDef column(String typeName, int type, int size, int scale) {
        return new ColumnDef("v", typeName, type, size, scale, true, null, false, "", 1);
    }
}
