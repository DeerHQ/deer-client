package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Gli editor chiusi da poco, in memoria e sul disco. */
class ClosedTabsTest {
    private static WorkspaceState.Editor editor(String text) {
        return new WorkspaceState.Editor("SQL 1", "c1", text, "");
    }

    private static ClosedTabs open(Path file) {
        return new ClosedTabs(file, Runnable::run, () -> true);
    }

    @Test
    void lUltimaChiusaTornaPerPrimaAncheDopoIlRiavvio(@TempDir Path dir) {
        Path file = dir.resolve("closed-tabs.json");
        ClosedTabs tabs = open(file);
        tabs.add(editor("SELECT 1"), 3);
        tabs.add(editor("SELECT 2"), 5);
        tabs.add(editor("  "), 0);
        ClosedTabs.Closed last = open(file).takeLast().orElseThrow();
        assertEquals(editor("SELECT 2"), last.editor());
        assertEquals(5, last.caret());
        assertEquals("SELECT 1", open(file).takeLast().orElseThrow().editor().text());
        assertFalse(Files.exists(file), "senza schede il file non serve");
    }

    @Test
    void oltreILimitiEsconoLePiuVecchie(@TempDir Path dir) {
        ClosedTabs tabs = open(dir.resolve("c.json"));
        for (int i = 0; i < ClosedTabs.MAX_TABS + 3; i++) {
            tabs.add(editor("SELECT " + i), 0);
        }
        assertEquals(ClosedTabs.MAX_TABS, tabs.size());
        tabs.add(editor("x".repeat(ClosedTabs.MAX_CHARS - 10)), 0);
        assertTrue(tabs.size() < 5, "resta ciò che sta nello spazio: " + tabs.size());
    }

    @Test
    void lePasswordNonArrivanoSulDisco(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("c.json");
        ClosedTabs tabs = open(file);
        tabs.add(editor("ALTER ROLE app PASSWORD 'segretissima'"), 0);
        assertFalse(Files.readString(file).contains("segretissima"));
        assertTrue(tabs.takeLast().orElseThrow().editor().text().contains("segretissima"),
                "nella stessa sessione il testo torna identico");
        tabs.add(editor("SELECT 1"), 0);
        tabs.forget();
        assertFalse(Files.exists(file));
    }
}
