package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.h2.tools.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Un server TCP di H2 ({@code jdbc:h2:tcp:}), nella stessa JVM: la lettura
 * a pagine dal cursore del server
 * ({@code ResultRemote}) senza righe perse o ripetute, con l'auto-commit
 * acceso e spento. I viaggi con la latenza simulata li conta
 * {@code LiveFetchTest} con {@code scripts/live-engine.sh h2-server}.
 */
class H2ServerTcpTest {
    private static final int ROWS = 5_000;
    private static final int PAGE = 200;

    /** Un server H2 come lo apre l'utente: con l'URL scritto a mano. */
    private static ConnectionProfile server(int port, boolean autoCommit) {
        return new ConnectionProfile("id-1", "prova", "h2", "", 0, "", "sa",
                "jdbc:h2:tcp://127.0.0.1:" + port + "/negozio", Map.of(), Environment.DEV, "", false, autoCommit,
                false);
    }

    @Test
    void lePagineDalServerNonPerdonoNeRipetonoRighe(@TempDir Path dir) throws Exception {
        int port;
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        Server server = Server.createTcpServer("-tcpPort", String.valueOf(port), "-ifNotExists", "-baseDir",
                dir.resolve("server").toString()).start();
        try {
            var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
            try (DatabaseSession s = factory.open(server(port, true), null)) {
                s.execute("CREATE TABLE righe AS SELECT X AS id, CAST(REPEAT('x', 50) AS VARCHAR(50)) AS testo "
                        + "FROM SYSTEM_RANGE(1, " + ROWS + ")", ExecutionOptions.DEFAULT).get(60, TimeUnit.SECONDS);
            }
            for (boolean autoCommit : new boolean[] {true, false}) {
                try (DatabaseSession s = factory.open(server(port, autoCommit), null)) {
                    var first = (ExecutionResult.Rows) s.execute("SELECT id, testo FROM righe ORDER BY id",
                            ExecutionOptions.DEFAULT.withDeferredOrigin(true)).get(60, TimeUnit.SECONDS);
                    List<Long> ids = new ArrayList<>();
                    first.rows().forEach(r -> ids.add(((Number) r.getFirst()).longValue()));
                    assertEquals(PAGE, first.rows().size(), "auto-commit " + autoCommit + ": prima pagina");
                    boolean more = first.hasMore();
                    while (more) {
                        var page = s.fetchMore(PAGE).get(60, TimeUnit.SECONDS);
                        page.rows().forEach(r -> ids.add(((Number) r.getFirst()).longValue()));
                        more = page.hasMore();
                    }
                    assertEquals(ROWS, ids.size(), "auto-commit " + autoCommit + ": righe");
                    for (int i = 0; i < ROWS; i++) {
                        assertEquals(i + 1, ids.get(i), "auto-commit " + autoCommit + ": riga persa o ripetuta");
                    }
                    assertTrue(s.fetchMore(PAGE).get(60, TimeUnit.SECONDS).rows().isEmpty(),
                            "dopo l'ultima pagina il cursore è chiuso");
                    if (!autoCommit) {
                        s.rollback().join();
                    }
                }
            }
        } finally {
            server.stop();
        }
    }

    /**
     * Un server H2 con utente e password: il plugin dice che le vuole,
     * la password giusta apre, una sbagliata no. La password è generata qui.
     */
    @Test
    void unServerConPasswordSiApreSoloConQuellaGiusta(@TempDir Path dir) throws Exception {
        int port;
        try (var free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        Server server = Server.createTcpServer("-tcpPort", String.valueOf(port), "-ifNotExists", "-baseDir",
                dir.resolve("server").toString()).start();
        String url = "jdbc:h2:tcp://127.0.0.1:" + port + "/protetto";
        ConnectionProfile profile = new ConnectionProfile("id-2", "protetto", "h2", "", 0, "", "ada", url, Map.of(),
                Environment.DEV, "", false, true, false);
        String password = UUID.randomUUID().toString();
        var plugin = new H2Plugin();
        assertTrue(plugin.usesCredentials(url), "un server H2 vuole utente e password");
        assertFalse(plugin.usesCredentials(""), "un file H2 no");
        try {
            var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
            // Alla prima connessione il server crea il database con questo utente e questa password.
            try (DatabaseSession s = factory.open(profile, Secret.of(password))) {
                s.execute("CREATE TABLE t (id INT)", ExecutionOptions.DEFAULT).get(60, TimeUnit.SECONDS);
            }
            try (DatabaseSession s = factory.open(profile, Secret.of(password))) {
                var r = (ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT)
                        .get(60, TimeUnit.SECONDS);
                assertEquals(0L, ((Number) r.rows().getFirst().getFirst()).longValue());
            }
            assertThrows(Exception.class, () -> factory.open(profile, Secret.of(password + "-sbagliata")).close(),
                    "una password sbagliata non apre");
        } finally {
            server.stop();
        }
    }
}
