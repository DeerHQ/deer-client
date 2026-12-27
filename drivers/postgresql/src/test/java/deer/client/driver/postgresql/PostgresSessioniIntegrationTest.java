package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Monitor delle sessioni e ricerca su un PostgreSQL vero. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}, come {@link PostgresIntegrationTest}; non
 * chiude né interrompe sessioni d'altri.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresSessioniIntegrationTest {

    private static ConnectionProfile profile() {
        URI u = PostgresIntegrationTest.server();
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                true);
    }

    @Test
    void ilMonitorElencaLaSessioneDellEditorEInterrompeSoloLaPropria(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            var rows = (ExecutionResult.Rows) s.execute("SELECT pg_backend_pid()::text", ExecutionOptions.DEFAULT)
                    .join();
            String editorPid = (String) rows.rows().getFirst().getFirst();
            List<List<String>> sessions = s.metadata().sessions().join();
            assertTrue(sessions.stream().allMatch(r -> r.size() == 7), sessions.toString());
            assertTrue(sessions.stream().anyMatch(r -> r.getFirst().equals(editorPid)), sessions.toString());
            // Interrompere l'editor inattivo non fa nulla e non chiude la sessione.
            s.metadata().cancelSession(editorPid).join();
            var again = (ExecutionResult.Rows) s.execute("SELECT 1", ExecutionOptions.DEFAULT).join();
            assertEquals(1, again.rows().size());
        }
    }

    @Test
    void laRicercaTrovaTabelleEColonneDelloScriptDiProva(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            List<MetaNode> found = s.metadata().search("CLIENT*", Set.of(MetaKind.TABLE, MetaKind.COLUMN), 0).join();
            assertTrue(found.stream().anyMatch(n -> n.kind() == MetaKind.TABLE && n.name().equals("clienti")
                    && "public".equals(n.schema())), found.toString());
            assertTrue(found.stream().anyMatch(n -> n.kind() == MetaKind.COLUMN && n.name().equals("cliente_id")
                    && "ordini".equals(n.table())), found.toString());
            assertTrue(found.stream().noneMatch(n -> "pg_catalog".equals(n.schema())), found.toString());
        }
    }

    /** Con il commit manuale, dopo un errore PostgreSQL rifiuta tutto fino al rollback. */
    @Test
    void dopoUnErroreSenzaModificheInSospesoSiRiprovaSubito(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        ConnectionProfile manual = PostgresIntegrationTest.profile(u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), false);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(manual, pw, dir)) {
            s.execute("CREATE TEMP TABLE", ExecutionOptions.DEFAULT).handle((r, e) -> null).join();
            assertTrue(s.execute("SELECT 1", ExecutionOptions.DEFAULT).handle((r, e) -> e != null).join(),
                    "la transazione è interrotta");
            s.clearFailure().join();
            s.execute("CREATE TEMP TABLE prova_sessione (x INT)", ExecutionOptions.DEFAULT).join();
            assertTrue(s.transactionPending());
            // Con una modifica in sospeso decide l'utente.
            s.clearFailure().join();
            s.execute("INSERT INTO prova_sessione VALUES (1)", ExecutionOptions.DEFAULT).join();
            s.rollback().join();
        }
    }
}
