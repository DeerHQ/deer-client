package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SqlTemplate;
import deer.client.app.features.SqlTemplates;
import deer.client.app.objects.ConnectionFilter;
import deer.client.app.objects.NavigatorStore;
import deer.client.app.save.FileFermo;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.tools.SavedTasks;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Preferiti, modelli SQL, segnalibri e attività salvate con il loro file fermo. */
class FilePreferitiFermiTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false);
    }

    @Test
    void lePreferiteSiLeggonoESiScrivonoInCoda() throws Exception {
        Path file = dir.resolve(FavoriteQueries.FILE_NAME);
        new FavoriteQueries(dir).put(new FavoriteQueries.Favorite("a", "Prima", "", "SELECT 1", null));
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var loading = FileTurns.submit(writes, file, () -> new FavoriteQueries(dir));
            var put = FileTurns.submit(writes, file, () -> {
                loading.join().put(new FavoriteQueries.Favorite("b", "Seconda", "", "SELECT 2", null));
                return null;
            });
            var remove = FileTurns.submit(writes, file, () -> {
                loading.join().remove("a");
                return null;
            });
            assertFalse(loading.isDone() || put.isDone() || remove.isDone(), "chi chiede non aspetta il file");
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        assertEquals(List.of("b"), new FavoriteQueries(dir).all().stream().map(FavoriteQueries.Favorite::id)
                .toList());
    }

    @Test
    void iModelliSiLeggonoMentreIlFileNonSiScrive() throws Exception {
        SqlTemplates templates = new SqlTemplates(dir);
        try (FileFermo fermo = new FileFermo(writes, templates.file())) {
            templates.setAll(List.of(new SqlTemplate("mio", "", "SELECT 1")));
            var saved = FileTurns.submit(writes, templates.file(), () -> {
                templates.save();
                return null;
            });
            assertFalse(saved.isDone(), "chi chiede non aspetta il file");
            assertTimeoutPreemptively(LIMIT, () -> assertTrue(templates.find("mio").isPresent()));
            assertFalse(Files.exists(templates.file()));
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        assertEquals("mio", new SqlTemplates(dir).all().getFirst().name());
    }

    @Test
    void iSegnalibriEIFiltriValgonoSubitoEIlFileHaLUltimoStato() throws Exception {
        NavigatorStore store = new NavigatorStore(dir.resolve(NavigatorStore.FILE_NAME));
        ConnectionFilter filter = new ConnectionFilter("vend*", "", "", "");
        try (FileFermo fermo = new FileFermo(writes, store.file())) {
            var first = store.addBookmarkLater(writes, "p1", table("clienti"));
            var second = store.addBookmarkLater(writes, "p1", table("ordini"));
            var third = store.removeBookmarkLater(writes, "p1", table("clienti"));
            var fourth = store.setFilterLater(writes, "p1", filter);
            assertFalse(first.isDone() || second.isDone() || third.isDone() || fourth.isDone(),
                    "chi chiede non aspetta il file");
            assertTimeoutPreemptively(LIMIT, () -> {
                assertFalse(store.isBookmarked("p1", table("clienti")));
                assertEquals(filter, store.filter("p1"));
            });
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
        }
        NavigatorStore again = new NavigatorStore(store.file());
        assertEquals(List.of("ordini"), again.bookmarks().stream().map(b -> b.node().name()).toList());
        assertEquals(filter, again.filter("p1"));
    }

    @Test
    void leAttivitaSalvateSiLeggonoDopoLeModificheChieste() throws Exception {
        SavedTasks store = new SavedTasks(dir);
        try (FileFermo fermo = new FileFermo(writes, dir.resolve("tasks.json"))) {
            var first = store.saveLater(writes, task("uno"));
            var second = store.saveLater(writes, task("due"));
            var deleted = store.deleteLater(writes, task("uno"));
            var read = store.allLater(writes);
            assertFalse(first.isDone() || second.isDone() || deleted.isDone() || read.isDone(),
                    "chi chiede non aspetta il file");
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT));
            assertEquals(List.of("due"), read.join().stream().map(SavedTasks.Task::name).toList());
        }
    }

    private static SavedTasks.Task task(String name) {
        return new SavedTasks.Task(name, SavedTasks.Kind.EXPORT, "p1", List.of(), "CSV", "out", "", "", "", false,
                0);
    }
}
