package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.platform.common.DirectoryResolver;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Una sessione che non si rilegge non si perde. */
class SessioneIlleggibileTest {
    @TempDir
    Path home;
    private String previous;

    @BeforeEach
    void prepara() {
        previous = System.setProperty(DirectoryResolver.HOME_PROPERTY, home.toString());
    }

    @AfterEach
    void ripristina() {
        if (previous == null) {
            System.clearProperty(DirectoryResolver.HOME_PROPERTY);
        } else {
            System.setProperty(DirectoryResolver.HOME_PROPERTY, previous);
        }
    }

    @Test
    void unaSessioneTroncataRestaDaParteDopoIlSalvataggio() throws Exception {
        Path session = Files.createDirectories(home.resolve("data")).resolve("session.json");
        for (String broken : List.of("{\"editors\":[{\"text\":\"SELECT 1;\"}", "{\"editors\":[{\"text\":\"SELECT 2;\"}")) {
            Files.writeString(session, broken);
            try (AppContext app = new AppContext()) {
                app.preloadWorkspace();
                app.writeWorkspace(app.readWorkspace()).get();
                Path aside = app.takeUnreadableSession().orElseThrow();
                assertEquals(broken, Files.readString(aside));
                assertTrue(app.takeUnreadableSession().isEmpty(), "l'avviso si ripete");
            }
            assertTrue(Files.readString(session).contains("editors"));
        }
    }

    @Test
    void unoScriptDiVentunMilioniDiCaratteriTornaConLeAltreSchede() throws Exception {
        var small = new WorkspaceState.Editor("bozza", "", "SELECT 4821;", "", "", true);
        var big = new WorkspaceState.Editor("grande", "", "-- " + "x".repeat(21_000_000), "", "", true);
        try (AppContext first = new AppContext()) {
            first.writeWorkspace(new WorkspaceState(List.of(small, big), 0)).get();
        }
        try (AppContext next = new AppContext()) {
            next.preloadWorkspace();
            List<WorkspaceState.Editor> restored = next.readWorkspace().editors();
            assertEquals(2, restored.size());
            assertEquals(small, restored.getFirst());
            assertEquals(big.text().length(), restored.getLast().text().length());
            assertTrue(next.takeUnreadableSession().isEmpty());
        }
    }
}
