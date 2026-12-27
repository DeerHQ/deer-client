package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La conferma di un'istruzione distruttiva sul motore vero: nomina il
 * database su cui la connessione lavora in quel momento, anche dopo una
 * {@code USE}. Nessuna delle istruzioni parte.
 */
@Tag(LiveEngine.TAG)
class LiveConfirmationTest {
    private static String asked(DatabaseSession s) {
        CompletionException e = assertThrows(CompletionException.class,
                () -> s.execute("DROP TABLE tabella_che_non_esiste", ExecutionOptions.DEFAULT).join());
        assertTrue(e.getCause() instanceof ConfirmationRequiredException, () -> "errore: " + e.getCause());
        return e.getCause().getMessage();
    }

    @Test
    void la_conferma_nomina_connessione_e_database() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open(engine.profile(true))) {
            String said = asked(s);
            assertTrue(said.contains("«" + engine.profile().name() + "»"), said);
            assertTrue(engine.profile().database().isEmpty()
                    || said.contains("database «" + engine.profile().database() + "»"), said);
        }
    }

    @Test
    void dopo_una_use_si_lavora_e_si_conferma_sul_database_nuovo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String other = other(engine);
        try (DatabaseSession s = engine.open(engine.profile(true))) {
            String first = current(engine, s);
            s.execute("USE " + other, ExecutionOptions.DEFAULT).join();
            assertEquals(other, current(engine, s));
            assertEquals(other, s.databaseName());
            assertTrue(asked(s).contains("database «" + other + "»"));

            // La connessione riaperta riprende il database scelto, o su SQL Server quello del profilo: la
            // conferma nomina quello su cui si lavora davvero.
            boolean kept = !engine.id().equals("sqlserver");
            s.forceClose().join();
            assertEquals(kept ? other : first, current(engine, s));
            assertEquals(kept ? other : engine.profile().database(), s.databaseName());
            assertTrue(asked(s).contains("database «" + s.databaseName() + "»"));
        }
    }

    @Test
    void una_use_tra_le_query_d_avvio_vale_per_la_connessione() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String other = other(engine);
        ConnectionProfile p = engine.profile(true);
        try (DatabaseSession s = engine.open(p.withOptions(p.options().withStartup(List.of("USE " + other), "",
                "")))) {
            assertEquals(other, current(engine, s));
            assertEquals(other, s.databaseName());
        }
    }

    private static String other(LiveEngine engine) {
        String other = switch (engine.id()) {
            case "mysql", "mariadb" -> "information_schema";
            case "sqlserver" -> "msdb";
            case "clickhouse" -> "system";
            default -> null;
        };
        assumeTrue(other != null, "il motore non cambia database con USE");
        return other;
    }

    /** Il database su cui lavora davvero il server. */
    private static String current(LiveEngine engine, DatabaseSession s) {
        String asks = switch (engine.id()) {
            case "sqlserver" -> "DB_NAME()";
            case "clickhouse" -> "currentDatabase()";
            default -> "DATABASE()";
        };
        return LiveEngine.rows(s, "SELECT " + asks).getFirst().getFirst().toString();
    }
}
