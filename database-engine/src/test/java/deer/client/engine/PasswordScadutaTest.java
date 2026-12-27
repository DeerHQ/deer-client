package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.driver.h2.H2Plugin;
import deer.client.drivers.DriverLibrary;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * La password scaduta: il plugin riconosce l'errore e la fabbrica la cambia
 * con l'istruzione del plugin. Il motore di prova è H2, con un plugin che
 * tratta «password sbagliata» come «password scaduta» e la cambia con
 * {@code ALTER USER}.
 */
class PasswordScadutaTest {
    @TempDir
    Path dir;
    private final String db = "scaduta-" + UUID.randomUUID();
    private final List<String> sqlSeen = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** H2 che chiama «scaduta» la password rifiutata (SQLState 28000). */
    private final class Expiring implements DatabasePlugin {
        private final H2Plugin h2 = new H2Plugin();
        private final boolean changeable;

        Expiring(boolean changeable) {
            this.changeable = changeable;
        }

        @Override
        public String id() {
            return "scade";
        }

        @Override
        public String displayName() {
            return "Scade";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return false;
        }

        @Override
        public SqlFlavor flavor() {
            return h2.flavor();
        }

        @Override
        public DriverSource driverSource() {
            return h2.driverSource();
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return profile.customUrl();
        }

        @Override
        public boolean passwordExpired(String sqlState, int vendorCode, String message) {
            return "28000".equals(sqlState);
        }

        @Override
        public Optional<String> changePasswordSql(String user, char[] newPassword) {
            if (!changeable) {
                return Optional.empty();
            }
            String sql = "ALTER USER " + user + " SET PASSWORD " + stringLiteral(new String(newPassword));
            sqlSeen.add(sql);
            return Optional.of(sql);
        }
    }

    private ConnectionFactory factory(boolean changeable) {
        return new ConnectionFactory(new PluginRegistry(List.of(new Expiring(changeable))),
                new DriverLibrary(dir.resolve("drivers")));
    }

    private ConnectionProfile profile() {
        return new ConnectionProfile("s", "scade", "scade", "", 0, "", "sa", "jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1",
                Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
    }

    @Test
    void laPasswordScadutaSiRiconosceESiCambiaConLIstruzioneDelPlugin() throws Exception {
        ConnectionFactory f = factory(true);
        // La prima apertura crea l'utente con la password «vecchia».
        f.open(profile(), Secret.of("vecchia")).close();
        var e = assertThrows(PasswordExpiredException.class, () -> f.open(profile(), Secret.of("sbagliata")));
        assertTrue(e.changeable());
        assertSame(e, PasswordExpiredException.find(new RuntimeException(e)));
        f.changeExpiredPassword(profile(), Secret.of("vecchia"), Secret.of("nuova'1"), RouteSecrets.none());
        List<String> run = sqlSeen.stream().filter(s -> s.contains("nuova")).toList();
        assertEquals(1, run.size(), "l'istruzione si esegue una volta");
        assertTrue(run.getFirst().endsWith("'nuova''1'"), "il letterale si scrive con l'apice raddoppiato");
        f.open(profile(), Secret.of("nuova'1")).close();
        assertThrows(PasswordExpiredException.class, () -> f.open(profile(), Secret.of("vecchia")));
    }

    @Test
    void unPluginCheNonSaCambiarlaLoDiceSenzaAprireNiente() throws Exception {
        ConnectionFactory f = factory(false);
        f.open(profile(), Secret.of("vecchia")).close();
        var e = assertThrows(PasswordExpiredException.class, () -> f.test(profile(), Secret.of("x")));
        assertFalse(e.changeable());
        var no = assertThrows(DatabaseException.class, () -> f.changeExpiredPassword(profile(), Secret.of("vecchia"),
                Secret.of("nuova"), RouteSecrets.none()));
        assertTrue(no.getMessage().contains("non permette"), no.getMessage());
    }
}
