package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.DatabaseManagement;
import deer.client.db.admin.DatabaseManagement.Action;
import deer.client.db.admin.DatabaseManagement.Database;
import deer.client.db.admin.DatabaseManagement.NewDatabase;
import deer.client.engine.DatabaseSession;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Sul motore vero: parametri del server letti, e dove si gestiscono i database uno di prova si crea,
 * cambia modello di recupero, si scollega e ricollega, va offline e online, si rinomina e si elimina.
 */
@Tag(LiveEngine.TAG)
class LiveDatabaseAdminTest {
    private static final String NAME = "dc_prova_db";
    private static final String RENAMED = "dc_prova_db_bis";

    @Test
    void unDatabaseDiProvaPassaDaOgniStato() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            Optional<DatabaseManagement> offered = s.plugin().admin().management();
            assumeTrue(offered.isPresent(), engine.id() + ": non gestisce database né parametri");
            DatabaseManagement m = offered.get();
            assertTrue(!s.metadata().read(m::serverSettings).join().isEmpty());
            assumeTrue(m.managesDatabases(), engine.id() + ": solo parametri");
            try {
                run(s, m.create(new NewDatabase(NAME, "", "", "", "", "SIMPLE")).statements());
                assertEquals("SIMPLE", find(s, m, NAME).recovery());

                var recovery = s.metadata().read(c -> m.properties(c, NAME)).join().stream()
                        .filter(p -> p.id().equals("RECOVERY")).findFirst().orElseThrow();
                var change = m.alter(NAME, recovery, "FULL");
                run(s, change.statements());
                assertEquals("FULL", find(s, m, NAME).recovery());
                run(s, change.inverse());
                assertEquals("SIMPLE", find(s, m, NAME).recovery());

                List<String> files = s.metadata().read(c -> m.files(c, NAME)).join();
                var detach = m.act(Action.DETACH, find(s, m, NAME), null, files);
                run(s, detach.statements());
                run(s, detach.inverse());
                assertTrue(find(s, m, NAME).online());

                var offline = m.act(Action.OFFLINE, find(s, m, NAME), null, List.of());
                run(s, offline.statements());
                assertEquals("OFFLINE", find(s, m, NAME).state());
                run(s, offline.inverse());

                run(s, m.act(Action.RENAME, find(s, m, NAME), RENAMED, List.of()).statements());
                run(s, m.act(Action.DROP, find(s, m, RENAMED), null, List.of()).statements());
            } finally {
                for (String name : List.of(NAME, RENAMED)) {
                    LiveEngine.attempt(s, "DROP DATABASE " + name);
                }
            }
        }
    }

    private static void run(DatabaseSession s, List<AdminStatement> statements) {
        s.admin().run(statements, true, line -> {}).join();
    }

    private static Database find(DatabaseSession s, DatabaseManagement m, String name) throws Exception {
        return s.metadata().read(m::databases).join().stream().filter(d -> d.name().equals(name)).findFirst()
                .orElseThrow();
    }
}
