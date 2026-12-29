package deer.client.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QueryHistoryTest {
    @Test
    void laCronologiaSiFiltraEResta(@TempDir Path dir) throws Exception {
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Locale", "SELECT * FROM clienti", 12, true, null);
            h.add("c1", "Locale", "SELECT 100% FROM t", 3, false, "errore");
        }
        try (var h = new QueryHistory(dir)) {
            assertEquals(2, h.recent(10, "").size());
            assertEquals(1, h.recent(10, "clienti").size());
            assertEquals(1, h.recent(10, "100%").size(), "il % del filtro è un carattere, non un jolly");
            assertFalse(h.recent(10, "100%").getFirst().success());
        }
    }

    @Test
    void unElencoLeggeSoloLInizioDiUnaQueryLungaEIlTestoInteroSiChiedeDopo(@TempDir Path dir) throws Exception {
        String sql = "INSERT INTO clienti VALUES " + "(1, 'Ada è 😀'),\n".repeat(50_000) + "(2, 'fine')";
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Locale", "SELECT 1", 12, true, null);
            h.add("c1", "Locale", sql, 12, true, null);
            var entries = h.recent(10, "fine", 100);
            assertEquals(1, entries.size(), "il filtro cerca in tutta la query, non solo nell'inizio");
            assertEquals(sql.substring(0, sql.offsetByCodePoints(0, 100)), entries.getFirst().sql());
            assertEquals(java.util.Optional.of(sql), h.sql(entries.getFirst().id()));
            assertEquals("SELECT 1", h.recent(10, "", 100).get(1).sql());
            assertEquals(sql, h.recent(10, "").getFirst().sql());
            h.clear();
            assertEquals(java.util.Optional.empty(), h.sql(entries.getFirst().id()));
        }
    }

    @Test
    void ilFiltroIgnoraLeMaiuscoleAncheNelleLettereAccentate(@TempDir Path dir) throws Exception {
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Negozio", "SELECT 'CITTÀ 100%'", 12, true, null);
            h.add("c1", "Negozio", "SELECT 'CITTA'", 12, true, null);
            h.add("c1", "Negozio", "SELECT 'città_2'", 12, true, null);
            assertEquals(2, h.recent(10, "cittÀ").size());
            assertEquals(2, h.recent(10, "CITTà").size());
            assertEquals(1, h.recent(1, "città").size(), "il limite conta le voci trovate");
            assertEquals("SELECT", h.recent(10, "à 100%", 6).getFirst().sql());
            assertEquals(1, h.recent(10, "À_").size(), "% e _ restano caratteri");
        }
    }

    @Test
    void iFileDellaCronologiaSonoLeggibiliSoloDalProprietario(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(deer.client.core.PrivateFiles.posix(dir));
        java.util.Set<java.nio.file.attribute.PosixFilePermission> owner =
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------");
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Locale", "SELECT 1", 1, true, null);
            int seen = 0;
            for (String name : new String[] {"history.db", "history.db-wal", "history.db-shm", "history.db-journal"}) {
                Path f = dir.resolve(name);
                if (java.nio.file.Files.exists(f)) {
                    assertEquals(owner, java.nio.file.Files.getPosixFilePermissions(f), name);
                    seen++;
                }
            }
            org.junit.jupiter.api.Assertions.assertTrue(seen >= 2, "ci sono il database e il registro WAL");
        }
    }

    @Test
    void unaCronologiaEsistenteVieneRistrettaAllApertura(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(deer.client.core.PrivateFiles.posix(dir));
        var open = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--");
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Locale", "SELECT 1", 1, true, null);
        }
        // Come li lasciava una versione precedente: leggibili da tutti.
        Path db = dir.resolve("history.db");
        java.nio.file.Files.setPosixFilePermissions(db, open);
        Path wal = dir.resolve("history.db-wal");
        java.nio.file.Files.write(wal, new byte[0]);
        java.nio.file.Files.setPosixFilePermissions(wal, open);
        try (var h = new QueryHistory(dir)) {
            var owner = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------");
            assertEquals(owner, java.nio.file.Files.getPosixFilePermissions(db));
            if (java.nio.file.Files.exists(wal)) {
                assertEquals(owner, java.nio.file.Files.getPosixFilePermissions(wal));
            }
            assertEquals(1, h.recent(10, "").size(), "le voci restano");
        }
    }

    @Test
    void leVociVecchieScadono(@TempDir Path dir) throws Exception {
        try (var h = new QueryHistory(dir)) {
            java.time.Instant now = java.time.Instant.now();
            h.addAt(now.minus(java.time.Duration.ofDays(120)), "SELECT 'vecchia'");
            h.addAt(now.minus(java.time.Duration.ofDays(30)), "SELECT 'recente'");
            assertEquals(0, h.purgeOlderThan(0), "zero vuol dire tenere tutto");
            assertEquals(2, h.recent(10, "").size());
            assertEquals(1, h.purgeOlderThan(90));
            assertEquals("SELECT 'recente'", h.recent(10, "").getFirst().sql());
        }
    }
}
