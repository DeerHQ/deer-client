package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il file del navigator fermo o che non si scrive. */
class NavigatorStoreFermoTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false);
    }

    @Test
    void conLaScritturaFermaIlFiltroSiLegge() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        NavigatorStore store = new NavigatorStore(dir.resolve(NavigatorStore.FILE_NAME), (file, data) -> {
            started.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            file.write(data);
        });
        ConnectionFilter first = new ConnectionFilter("vend*", "", "", "");
        ConnectionFilter second = new ConnectionFilter("acq*", "", "", "");
        CompletableFuture<Void> direct = CompletableFuture.runAsync(() -> {
            try {
                store.setFilter("p1", first);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        try {
            assertTrue(started.await(30, TimeUnit.SECONDS));
            assertTimeoutPreemptively(LIMIT, () -> assertEquals(first, store.filter("p1")));
            CompletableFuture<?> later = assertTimeoutPreemptively(LIMIT,
                    () -> store.setFilterLater(writes, "p1", second));
            assertTimeoutPreemptively(LIMIT, () -> assertEquals(second, store.filter("p1")));
            assertFalse(direct.isDone() || later.isDone());
        } finally {
            release.countDown();
        }
        direct.get(30, TimeUnit.SECONDS);
        assertTrue(writes.drain(LIMIT));
        assertEquals(second, new NavigatorStore(store.file()).filter("p1"));
    }

    @Test
    void lErroreArrivaAncheSeUnSegnalibroDellaSelezioneCEra() {
        IOException broken = new IOException("disco pieno");
        NavigatorStore store = new NavigatorStore(dir.resolve(NavigatorStore.FILE_NAME), (file, data) -> {
            throw broken;
        });
        assertThrows(IOException.class, () -> store.addBookmark("p1", table("clienti")));

        // Il già presente è l'ultimo della selezione.
        CompletableFuture<?> written = store.addBookmarksLater(writes, List.of(
                new NavigatorStore.Bookmark("p1", table("ordini")),
                new NavigatorStore.Bookmark("p1", table("clienti"))));

        assertSame(broken, assertThrows(CompletionException.class, written::join).getCause());
        assertTrue(store.isBookmarked("p1", table("ordini")));
    }
}
