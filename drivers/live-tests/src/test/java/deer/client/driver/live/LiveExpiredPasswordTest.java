package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PasswordExpiredException;
import deer.client.engine.RouteSecrets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Una password scaduta si cambia sul motore vero, e poi si entra con quella nuova. */
@Tag(LiveEngine.TAG)
class LiveExpiredPasswordTest {

    @Test
    void laPasswordScadutaSiCambiaESiRientraConQuellaNuova() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String user = "scaduta_" + UUID.randomUUID().toString().substring(0, 8);
        // Un apice e una barra rovesciata: il cambio li deve scrivere giusti.
        String old = "Aa1-" + UUID.randomUUID();
        String next = "Bb2'\\-" + UUID.randomUUID();
        List<String> create = engine.expiredUser(user, old);
        assumeFalse(create.isEmpty(), engine.id() + ": nessuna password scaduta da cambiare nella prova");
        ConnectionFactory factory = engine.factory();
        ConnectionProfile profile = engine.profileOf(user);
        try (DatabaseSession admin = engine.open()) {
            try {
                for (String sql : create) {
                    admin.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
                }
                try (Secret pw = Secret.of(old)) {
                    var expired = assertThrows(PasswordExpiredException.class, () -> factory.open(profile, pw));
                    assertTrue(PasswordExpiredException.find(expired) != null);
                }
                try (Secret pw = Secret.of(old); Secret fresh = Secret.of(next)) {
                    factory.changeExpiredPassword(profile, pw, fresh, RouteSecrets.none());
                }
                for (int i = 0; i < 2; i++) {
                    try (Secret pw = Secret.of(next); DatabaseSession s = factory.open(profile, pw)) {
                        assertInstanceOf(ExecutionResult.Rows.class,
                                s.execute("SELECT 1", ExecutionOptions.DEFAULT).join());
                    }
                }
            } finally {
                LiveEngine.attempt(admin, "DROP USER '" + user + "'@'%'");
            }
        }
    }
}
