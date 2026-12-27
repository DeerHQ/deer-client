package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il programma del ripristino si sceglie dal contenuto del file, non dall'estensione. */
class PostgresRipristinoTest {

    private final PostgresPlugin plugin = new PostgresPlugin();

    @Test
    void customETarVannoAPgRestoreEIlRestoAPsql(@TempDir Path dir) throws Exception {
        ConnectionProfile profile = PostgresIntegrationTest.profile("localhost", 5432, "negozio", "ada", true);
        assertEquals("pg_restore", program(profile, file(dir, "custom.sql", "PGDMP\u0001\u0010\0")));
        assertEquals("pg_restore", program(profile, file(dir, "tar.sql", tar("toc.dat"))));
        assertEquals("psql", program(profile, file(dir, "testo.dump", "-- PostgreSQL database dump\n")));
        assertEquals("psql", program(profile, file(dir, "altro.tar", tar("foto.jpg"))), "un tar qualunque");
        assertEquals("psql", program(profile, file(dir, "vuoto.dump", "")));
        assertEquals("psql", program(profile, dir.resolve("non-esiste.dump")));
    }

    @Test
    void pgRestoreRiceveIlDatabaseSiFermaAlPrimoErroreESenzaDatabaseUsaLUtente(@TempDir Path dir)
            throws Exception {
        Path dump = file(dir, "a.dump", "PGDMP");
        var named = plugin.restoreTool(PostgresIntegrationTest.profile("localhost", 5432, "negozio", "ada", true),
                dump).orElseThrow();
        assertTrue(named.arguments().contains("--dbname={database}"));
        assertTrue(named.arguments().contains("--exit-on-error"));
        assertEquals("PGPASSWORD", named.passwordVariable());
        var unnamed = plugin.restoreTool(PostgresIntegrationTest.profile("localhost", 5432, "", "ada", true), dump)
                .orElseThrow();
        assertTrue(unnamed.arguments().contains("--dbname={user}"));
    }

    @Test
    void cockroachNonHaUnRipristinoNemmenoConUnArchivio(@TempDir Path dir) throws Exception {
        assertTrue(new CockroachPlugin().restoreTool(
                PostgresIntegrationTest.profile("localhost", 26257, "negozio", "ada", true),
                file(dir, "a.dump", "PGDMP")).isEmpty());
    }

    private String program(ConnectionProfile profile, Path file) throws Exception {
        return plugin.restoreTool(profile, file).orElseThrow().program();
    }

    private static Path file(Path dir, String name, String content) throws Exception {
        return Files.write(dir.resolve(name), content.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** L'intestazione di un tar: il nome del primo file all'inizio e {@code ustar} al byte 257. */
    private static String tar(String firstEntry) {
        return firstEntry + "\0".repeat(257 - firstEntry.length()) + "ustar\0" + "00" + "\0".repeat(247);
    }
}
