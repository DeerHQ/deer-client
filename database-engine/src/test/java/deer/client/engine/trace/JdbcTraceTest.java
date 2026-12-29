package deer.client.engine.trace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JdbcTraceTest {
    @Test
    void laTracciaConservaGliSpaziNeiValoriDelleIstruzioni() {
        String sql = "UPDATE clienti SET attivo = 0 WHERE nome = 'A   B'";
        TraceEvent event = new TraceEvent(Instant.EPOCH, "prova", "executeUpdate", sql, List.of(), 0, 1, "");
        assertTrue(event.text().endsWith(" sql=" + sql));
        assertTrue(event.line().endsWith(" sql=" + sql));
    }

    @Test
    void iLetteraliDopoUnaParolaSegretaSiMascherano() {
        assertEquals("ALTER USER ada IDENTIFIED BY '«nascosto»'",
                TraceMasking.sql("ALTER USER ada IDENTIFIED BY 'segreta1'"));
        assertEquals("UPDATE utenti SET password = '«nascosto»' WHERE nome = 'ada'",
                TraceMasking.sql("UPDATE utenti SET password = 'x''y' WHERE nome = 'ada'"));
        assertEquals("SELECT 'ciao' FROM t", TraceMasking.sql("SELECT 'ciao' FROM t"));
    }

    @Test
    void iParametriSegretiNonSiVedono() {
        assertTrue(TraceMasking.mentionsSecret("INSERT INTO utenti (nome, pwd_hash) VALUES (?, ?)"));
        assertFalse(TraceMasking.mentionsSecret("INSERT INTO ordini (cliente, importo) VALUES (?, ?)"));
        assertEquals(TraceMasking.MASK, TraceMasking.parameter(true, "Ada"));
        assertEquals("Ada", TraceMasking.parameter(false, "Ada"));
        assertEquals("NULL", TraceMasking.parameter(true, null));
        assertEquals(TraceMasking.MASK, TraceMasking.parameter(false, "sk-abc"));
        assertEquals(TraceMasking.MASK, TraceMasking.parameter(false, "aB3dE5fG7hJ9kL1mN3pQ5rS"));
        assertEquals("2026-01-01 10:00:00.000", TraceMasking.parameter(false, "2026-01-01 10:00:00.000"));
        assertEquals("<3 byte>", TraceMasking.parameter(false, new byte[3]));
    }

    @Test
    void laTracciaRegistraEsecuzioniParametriERighe(@TempDir Path dir) throws SQLException {
        List<TraceEvent> events = new CopyOnWriteArrayList<>();
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("t.db"));
                Connection c = JdbcTrace.wrap(raw, "prova", events::add)) {
            assertTrue(JdbcTrace.isTraced(c));
            assertFalse(JdbcTrace.isTraced(raw));
            try (Statement st = c.createStatement()) {
                st.execute("CREATE TABLE utenti (nome TEXT, password TEXT)");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO utenti (nome, password) VALUES (?, ?)")) {
                ps.setString(1, "ada");
                ps.setString(2, "segreta");
                assertEquals(1, ps.executeUpdate());
                assertTrue(ps.getConnection() == c);
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT nome FROM utenti WHERE nome = ?")) {
                ps.setString(1, "ada");
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        assertEquals("ada", rs.getString(1));
                    }
                }
            }
            try (Statement st = c.createStatement()) {
                assertThrows(SQLException.class, () -> st.executeQuery("SELECT * FROM manca"));
            }
        }
        TraceEvent insert = events.stream().filter(e -> e.call().equals("executeUpdate")).findFirst().orElseThrow();
        assertEquals(List.of("1=" + TraceMasking.MASK, "2=" + TraceMasking.MASK), insert.parameters());
        assertEquals(1, insert.rows());
        assertEquals("prova", insert.connection());
        TraceEvent query = events.stream().filter(e -> e.call().equals("executeQuery")).findFirst().orElseThrow();
        assertEquals(List.of("1=ada"), query.parameters());
        TraceEvent read = events.stream().filter(e -> e.call().equals("ResultSet")).findFirst().orElseThrow();
        assertEquals(1, read.rows());
        TraceEvent error = events.stream().filter(e -> !e.error().isEmpty()).findFirst().orElseThrow();
        assertTrue(error.sql().contains("manca"));
        assertTrue(events.stream().anyMatch(e -> e.call().equals("close")));
        assertFalse(events.stream().anyMatch(e -> e.line().contains("segreta")));
    }

    @Test
    void laFabbricaAvvolgeLeConnessioniDelleSessioni(@TempDir Path dir) throws Exception {
        List<TraceEvent> events = new CopyOnWriteArrayList<>();
        ConnectionFactory f = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("d")));
        f.setConnectionDecorator((profile, c, main) -> JdbcTrace.wrap(c, profile.name() + (main ? "" : " (metadati)"),
                events::add));
        ConnectionProfile p = new ConnectionProfile("x", "Prova", "sqlite", "", 0, dir.resolve("s.db").toString(), "",
                "", Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
        try (DatabaseSession s = f.open(p, null)) {
            s.execute("SELECT 42", ExecutionOptions.DEFAULT).join();
            s.metadata().query("SELECT 1", 1).join();
        }
        assertTrue(events.stream().anyMatch(e -> e.sql().equals("SELECT 42") && e.connection().equals("Prova")),
                events.toString());
        assertTrue(events.stream().anyMatch(e -> e.connection().equals("Prova (metadati)")), events.toString());
    }
}
