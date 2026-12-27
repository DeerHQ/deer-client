package deer.client.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UltimaEsecuzioneTest {
    @Test
    void lUltimaEsecuzioneRiuscitaSiTrovaPerImpronta(@TempDir Path dir) throws Exception {
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Locale", "SELECT *\n  FROM clienti;", 120, true, null, 42);
            h.add("c1", "Locale", "SELECT * FROM clienti", 9, false, "errore", -1);
            h.add("c2", "Altro", "SELECT * FROM clienti", 5, true, null, 3);
            var last = h.lastRun("c1", "SELECT * FROM   clienti").orElseThrow();
            assertEquals(120, last.durationMillis());
            assertEquals(42, last.rows());
            assertEquals(5, h.lastRun(null, "SELECT * FROM clienti").orElseThrow().durationMillis());
            assertTrue(h.lastRun("c1", "SELECT 2").isEmpty());
        }
    }

    @Test
    void unaCronologiaDiPrimaSiAggiornaConLeColonneNuove(@TempDir Path dir) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("history.db"));
                var st = c.createStatement()) {
            st.execute("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, executed_at INTEGER NOT NULL, "
                    + "connection_id TEXT, connection_name TEXT, sql TEXT NOT NULL, duration_ms INTEGER NOT NULL, "
                    + "success INTEGER NOT NULL, message TEXT)");
            st.execute("INSERT INTO history (executed_at, sql, duration_ms, success) VALUES (1, 'SELECT 1', 2, 1)");
        }
        try (var h = new QueryHistory(dir)) {
            assertEquals(1, h.recent(10, "").size());
            assertTrue(h.lastRun(null, "SELECT 1").isEmpty(), "le voci di prima non hanno impronta");
            h.add(null, null, "SELECT 1", 4, true, null);
            assertEquals(-1, h.lastRun(null, "SELECT 1").orElseThrow().rows());
        }
    }

    @Test
    void lImprontaTieneGliSpaziEGliACapoCheContano() {
        differ("SELECT 'a b'", "SELECT 'a  b'");
        differ("SELECT 1 AS \"a b\"", "SELECT 1 AS \"a  b\"");
        differ("SELECT 1 AS `a b`", "SELECT 1 AS `a\nb`");
        differ("SELECT 1 AS [a b]", "SELECT 1 AS [a  b]");
        differ("SELECT 1 AS [a]] b]", "SELECT 1 AS [a]]  b]");
        differ("SELECT $x$a b$x$", "SELECT $x$a  b$x$");
        differ("SELECT 16 -- commento WHERE 1=0", "SELECT 16 -- commento\nWHERE 1=0");
        differ("SELECT 'a\\' b', 'c d'", "SELECT 'a\\' b', 'c  d'");
        assertEquals(QueryHistory.hash("SELECT 'a  b'  FROM t -- x\n  WHERE 1=1"),
                QueryHistory.hash("SELECT 'a  b'\nFROM t -- x  \r\nWHERE 1=1;"));
    }

    private static void differ(String a, String b) {
        assertTrue(!QueryHistory.hash(a).equals(QueryHistory.hash(b)), a + " / " + b);
    }

    @Test
    void unaVoceConLImprontaDiPrimaNonValePerUnAltroTesto(@TempDir Path dir) throws Exception {
        try (var h = new QueryHistory(dir)) {
            h.add("c1", "Locale", "SELECT 'a b'", 7, true, null, 3);
            h.add("c1", "Locale", "SELECT 'a  b'", 9, true, null, 1);
            // Come lo scriveva la versione di prima: la stessa impronta per i due testi.
            try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("history.db"));
                    var ps = c.prepareStatement("UPDATE history SET sql_hash = ?")) {
                ps.setString(1, QueryHistory.hash("SELECT 'a b'"));
                ps.executeUpdate();
            }
            assertEquals(3, h.lastRun("c1", "SELECT 'a b'").orElseThrow().rows());
        }
    }

    @Test
    void lImprontaIgnoraSpaziEPuntoEVirgola() {
        assertEquals(QueryHistory.hash("SELECT 1"), QueryHistory.hash("  SELECT\n 1 ;"));
        assertTrue(!QueryHistory.hash("SELECT 1").equals(QueryHistory.hash("SELECT 2")));
    }
}
