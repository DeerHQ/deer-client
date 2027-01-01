package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CascadeCountTest {
    private static final String[] SCHEMA = {
        "CREATE TABLE a (id INT PRIMARY KEY)",
        "CREATE TABLE b (x INT, y INT, a_id INT REFERENCES a(id) ON DELETE CASCADE, PRIMARY KEY (x, y))",
        "CREATE TABLE c (id INT PRIMARY KEY, bx INT, byy INT, FOREIGN KEY (bx, byy) REFERENCES b(x, y)"
                + " ON DELETE CASCADE)",
        "CREATE TABLE n (id INT PRIMARY KEY, a_id INT REFERENCES a(id) ON DELETE SET NULL)",
        "CREATE TABLE albero (id INT PRIMARY KEY, a_id INT REFERENCES a(id) ON DELETE CASCADE,"
                + " padre INT REFERENCES albero(id) ON DELETE CASCADE)",
        "INSERT INTO a VALUES (1), (2)",
        "INSERT INTO b VALUES (1, 1, 1), (1, 2, 1), (2, 1, 2)",
        "INSERT INTO c VALUES (1, 1, 1), (2, 1, 1), (3, 1, 2), (4, 2, 1)",
        "INSERT INTO n VALUES (1, 1), (2, 2)",
        "INSERT INTO albero VALUES (1, 1, NULL), (2, NULL, 1), (3, NULL, 2)",
        "UPDATE albero SET padre = 3 WHERE id = 1",
    };

    @TempDir
    Path dir;

    private static DatabaseSession session(String plugin, String url) throws Exception {
        ConnectionFactory.Opener opener = () -> {
            try {
                return DriverManager.getConnection(url);
            } catch (SQLException e) {
                throw DatabaseException.of(e);
            }
        };
        ConnectionProfile p = new ConnectionProfile("catena-" + plugin, "catena", plugin, "", 0, "catena", "", "",
                Map.of(), Environment.DEV, "", false, true, false);
        return new DatabaseSession(p, PluginRegistry.load().byId(plugin).orElseThrow(), opener.open(), opener);
    }

    private static long count(Connection c, String table) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static CascadeCount.Report run(DatabaseSession s, String sql) {
        return CascadeCount.run(s, List.of(new BoundStatement(sql, List.of())), CascadeCount.Limits.DEFAULT).join();
    }

    private static long rows(CascadeCount.Report r, String table, CascadeCount.Effect effect) {
        return r.entries().stream().filter(e -> e.effect() == effect && e.table().toLowerCase().endsWith(table))
                .mapToLong(CascadeCount.Entry::rows).sum();
    }

    private void cascade(String plugin, String url) throws Exception {
        try (Connection c = DriverManager.getConnection(url); Statement st = c.createStatement()) {
            for (String sql : SCHEMA) {
                st.execute(sql);
            }
        }
        try (DatabaseSession s = session(plugin, url)) {
            CascadeCount.Report r = run(s, "DELETE FROM a WHERE id = 1");
            assertFalse(r.truncated());
            assertEquals(1, rows(r, "a", CascadeCount.Effect.DELETE));
            assertEquals(2, rows(r, "b", CascadeCount.Effect.DELETE));
            assertEquals(3, rows(r, "c", CascadeCount.Effect.DELETE));
            assertEquals(3, rows(r, "albero", CascadeCount.Effect.DELETE), "il ciclo termina");
            assertEquals(1, rows(r, "n", CascadeCount.Effect.SET_NULL));
        }
        try (Connection c = DriverManager.getConnection(url)) {
            assertEquals(2, count(c, "a"), "il conteggio non scrive");
            assertEquals(3, count(c, "b"));
            assertEquals(4, count(c, "c"));
            assertEquals(3, count(c, "albero"));
            // La cancellazione vera toglie le stesse righe contate prima.
            try (Statement st = c.createStatement()) {
                if (plugin.equals("sqlite")) {
                    st.execute("PRAGMA foreign_keys = ON");
                }
                st.execute("DELETE FROM a WHERE id = 1");
            }
            assertEquals(3 - 2, count(c, "b"));
            assertEquals(4 - 3, count(c, "c"));
            assertEquals(3 - 3, count(c, "albero"));
            assertEquals(2, count(c, "n"));
        }
    }

    @Test
    void contaLaCascataSuH2() throws Exception {
        cascade("h2", "jdbc:h2:mem:catena;DB_CLOSE_DELAY=-1");
    }

    @Test
    void contaLaCascataSuSqlite() throws Exception {
        cascade("sqlite", "jdbc:sqlite:" + dir.resolve("catena.db"));
    }

    @Test
    void segnalaIlVincoloCheBloccaSuDuckdb() throws Exception {
        String url = "jdbc:duckdb:" + dir.resolve("catena.duckdb");
        try (DatabaseSession s = session("duckdb", url)) {
            s.execute("CREATE TABLE a (id INT PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE TABLE b (id INT PRIMARY KEY, a_id INT REFERENCES a(id))", ExecutionOptions.DEFAULT)
                    .join();
            s.execute("INSERT INTO a VALUES (1)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO b VALUES (1, 1)", ExecutionOptions.DEFAULT).join();
            CascadeCount.Report r = run(s, "DELETE FROM a");
            assertTrue(r.blocked());
            assertEquals(1, rows(r, "b", CascadeCount.Effect.BLOCK));
        }
    }
}
