package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ServerMessage;
import deer.client.sql.SqlFlavor;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** L'output del server passa dal plugin a chi lo chiede, una volta per istruzione, solo se acceso. */
class OutputDelServerTest {

    /** Un plugin su H2 in memoria che finge un pacchetto di output: accensione e una riga per istruzione. */
    private static final class EchoPlugin implements DatabasePlugin {
        final List<String> enabled = new CopyOnWriteArrayList<>();

        @Override
        public String id() {
            return "echo";
        }

        @Override
        public String displayName() {
            return "Echo";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("org.h2.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:h2:mem:echo";
        }

        @Override
        public void enableServerOutput(Connection connection) {
            enabled.add("on");
        }

        @Override
        public List<ServerMessage> serverOutput(Connection connection, Statement statement) throws SQLException {
            List<ServerMessage> out = new ArrayList<>(ServerMessage.fromWarnings(statement.getWarnings()));
            out.add(new ServerMessage(ServerMessage.Kind.OUTPUT, "eseguita"));
            return out;
        }
    }

    private static DatabaseSession session(EchoPlugin plugin, String name) throws SQLException {
        ConnectionProfile p = new ConnectionProfile("e", "echo", "echo", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
        Connection c = DriverManager.getConnection("jdbc:h2:mem:" + name, "sa", "");
        return new DatabaseSession(p, plugin, c, () -> {
            try {
                return DriverManager.getConnection("jdbc:h2:mem:" + name, "sa", "");
            } catch (SQLException e) {
                throw deer.client.db.DatabaseException.of(e);
            }
        });
    }

    @Test
    void lOutputArrivaSoloSeAccesoEDopoOgniIstruzione() throws Exception {
        EchoPlugin plugin = new EchoPlugin();
        try (DatabaseSession s = session(plugin, "uno")) {
            List<ServerMessage> got = new CopyOnWriteArrayList<>();
            s.execute("SELECT 1", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(), got);
            assertEquals(List.of(), plugin.enabled, "spento: il plugin non si accende");
            ExecutionOptions on = ExecutionOptions.DEFAULT.withServerOutput(got::addAll);
            s.execute("SELECT 1", on).join();
            s.execute("SELECT 2", on.confirm()).join();
            assertEquals(List.of("on"), plugin.enabled, "si accende una volta per connessione");
            assertEquals(2, got.size());
            assertEquals(new ServerMessage(ServerMessage.Kind.OUTPUT, "eseguita"), got.getFirst());
        }
    }

    @Test
    void lOutputArrivaAncheQuandoLIstruzioneFallisce() throws Exception {
        EchoPlugin plugin = new EchoPlugin();
        try (DatabaseSession s = session(plugin, "due")) {
            List<ServerMessage> got = new CopyOnWriteArrayList<>();
            try {
                s.execute("SELECT * FROM manca", ExecutionOptions.DEFAULT.withServerOutput(got::addAll)).join();
            } catch (CompletionException expected) {
                // L'errore è quello dell'istruzione; l'output è arrivato prima.
            }
            assertEquals(1, got.size());
        }
    }

    @Test
    void lAvvisoSqlEUnWarningLeNotificheNo() {
        SQLWarning chain = new SQLWarning("troncato", "01004");
        chain.setNextWarning(new SQLWarning("NOTICE: ciao", "00000"));
        List<ServerMessage> m = ServerMessage.fromWarnings(chain);
        assertEquals(List.of(new ServerMessage(ServerMessage.Kind.WARNING, "troncato"),
                new ServerMessage(ServerMessage.Kind.NOTICE, "NOTICE: ciao")), m);
        assertTrue(ServerMessage.fromWarnings(null).isEmpty());
    }
}
