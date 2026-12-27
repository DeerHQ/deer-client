package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Le letture in background della cartella degli script: vale l'ultima richiesta. */
class ScriptLoaderTest {
    private final Deque<Runnable> background = new ArrayDeque<>();
    private final Deque<Runnable> ui = new ArrayDeque<>();
    private final List<String> seen = new ArrayList<>();

    @Test
    void conDueRichiesteConcluseInOrdineInversoRestaLaPiuRecente() {
        ScriptLoader loader = new ScriptLoader(background::add, ui::add, (root, superseded) -> listing(root));
        load(loader, "vecchia");
        load(loader, "nuova");
        background.removeLast().run();
        background.removeFirst().run();
        runUi();
        assertEquals(List.of("letta nuova"), seen);
    }

    @Test
    void unRisultatoGiaInCodaSiButtaSeArrivaUnAltraRichiesta() {
        ScriptLoader loader = new ScriptLoader(background::add, ui::add, (root, superseded) -> listing(root));
        load(loader, "vecchia");
        background.remove().run();
        load(loader, "nuova");
        runUi();
        assertEquals(List.of(), seen);
        background.remove().run();
        runUi();
        assertEquals(List.of("letta nuova"), seen);
    }

    @Test
    void unaLetturaSaDiEssereSuperata() {
        List<Boolean> asked = new ArrayList<>();
        ScriptLoader loader = new ScriptLoader(background::add, ui::add, (root, superseded) -> {
            asked.add(superseded.getAsBoolean());
            return listing(root);
        });
        load(loader, "vecchia");
        load(loader, "nuova");
        background.remove().run();
        background.remove().run();
        assertEquals(List.of(true, false), asked);
    }

    @Test
    void ogniErroreDellUltimaRichiestaArrivaAllInterfaccia() {
        ScriptLoader loader = new ScriptLoader(background::add, ui::add, (root, superseded) -> {
            if (root.endsWith("io")) {
                throw new IOException("io");
            }
            throw new UncheckedIOException(new IOException("a meta"));
        });
        load(loader, "superata");
        load(loader, "io");
        background.remove().run();
        background.remove().run();
        runUi();
        load(loader, "altro");
        background.remove().run();
        runUi();
        assertEquals(List.of("errore IOException", "errore UncheckedIOException"), seen);
    }

    @Test
    void conLAppCheSiChiudeUnaRichiestaNonFaNiente() {
        ScriptLoader loader = new ScriptLoader(r -> {
            throw new RejectedExecutionException();
        }, ui::add, (root, superseded) -> listing(root));
        load(loader, "tardi");
        assertTrue(ui.isEmpty());
        assertEquals(List.of(), seen);
    }

    /** Un solo thread fa l'interfaccia, come in JavaFX; la lettura resta ferma finché la prova non la lascia andare. */
    @Test
    void unEventoDellInterfacciaSiElaboraPrimaCheFiniscaUnaLetturaLenta() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch shown = new CountDownLatch(1);
        AtomicBoolean finished = new AtomicBoolean();
        try (ExecutorService slow = Executors.newVirtualThreadPerTaskExecutor();
                ExecutorService oneThread = Executors.newSingleThreadExecutor()) {
            ScriptLoader loader = new ScriptLoader(slow, oneThread, (root, superseded) -> {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                finished.set(true);
                return listing(root);
            });
            try {
                oneThread.execute(() -> loader.load(Path.of("lenta"), n -> shown.countDown(), e -> { }));
                assertTrue(started.await(30, TimeUnit.SECONDS));
                assertEquals(false, oneThread.submit(finished::get).get(30, TimeUnit.SECONDS));
                assertEquals(1, shown.getCount());
            } finally {
                release.countDown();
            }
            assertTrue(shown.await(30, TimeUnit.SECONDS));
        }
    }

    private void load(ScriptLoader loader, String name) {
        loader.load(Path.of(name), n -> seen.add("letta " + n.entry().name()),
                e -> seen.add("errore " + e.getClass().getSimpleName()));
    }

    private void runUi() {
        while (!ui.isEmpty()) {
            ui.remove().run();
        }
    }

    private static ScriptFolder.Node listing(Path root) {
        return new ScriptFolder.Node(ScriptFolder.Entry.of(root, true), List.of());
    }
}
