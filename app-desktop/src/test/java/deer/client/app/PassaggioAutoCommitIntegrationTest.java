package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Due sessioni dello stesso profilo con una transazione ciascuna, su un
 * server vero: la scelta fatta su una non tocca l'altra, controllato da una
 * terza connessione. Gira solo con {@code DEER_CLIENT_TEST_PG}.
 */
@Tag("servizio")
class PassaggioAutoCommitIntegrationTest {
    private static final String TABLE = "dccommit_stato";

    @TempDir
    private Path dir;

    @Test
    void laSceltaDiUnaSessioneNonToccaLAltra() throws Exception {
        try (DatabaseSession shared = open(); DatabaseSession editor = open(); DatabaseSession outside = open()) {
            run(outside, "DROP TABLE IF EXISTS " + TABLE);
            run(outside, "CREATE TABLE " + TABLE + " (id integer PRIMARY KEY, prezzo integer NOT NULL)");
            try {
                run(outside, "INSERT INTO " + TABLE + " SELECT i, i * 10 FROM generate_series(1, 8) i");
                shared.setAutoCommit(false).join();
                editor.setAutoCommit(false).join();
                run(shared, "UPDATE " + TABLE + " SET prezzo = 228 WHERE id = 8");
                run(editor, "UPDATE " + TABLE + " SET prezzo = 226 WHERE id = 6");

                assertEquals(false, change(editor, null));
                assertEquals(List.of("60", "80"), prices(outside));
                assertTrue(editor.transactionPending() && shared.transactionPending());

                assertEquals(true, change(editor, false));
                assertEquals(List.of("60", "80"), prices(outside));
                assertTrue(editor.isAutoCommit() && shared.transactionPending() && !shared.isAutoCommit());

                assertEquals(true, change(shared, true));
                assertEquals(List.of("60", "228"), prices(outside));
            } finally {
                shared.rollback().join();
                editor.rollback().join();
                run(outside, "DROP TABLE " + TABLE);
            }
        }
    }

    private static boolean change(DatabaseSession s, Boolean answer) {
        return AutoCommitSwitch.change(s, true, () -> answer, Runnable::run).join();
    }

    private static List<String> prices(DatabaseSession s) {
        var rows = (ExecutionResult.Rows) s.execute("SELECT prezzo FROM " + TABLE + " WHERE id IN (6, 8) ORDER BY id",
                ExecutionOptions.DEFAULT).join();
        return rows.rows().stream().map(r -> String.valueOf(r.getFirst())).toList();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private DatabaseSession open() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("pg", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(profile, pw);
        }
    }
}
