package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** L'avviso che aspetta un salvataggio: chiuso, un file fermo non lo tiene in memoria. */
class AvvisoDiAttesaTest {
    private final CompletableFuture<Boolean> stuck = new CompletableFuture<>();

    @Test
    void aReleasedAlertIsNotKeptByTheStuckWrite() throws InterruptedException {
        WeakReference<Object> alert = shownAndClosed();
        for (int i = 0; i < 100 && alert.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull(alert.get());
    }

    private WeakReference<Object> shownAndClosed() {
        Object alert = new byte[1024];
        Fx.whileHeld(stuck, alert, held -> { }).run();
        return new WeakReference<>(alert);
    }

    @Test
    void anOpenAlertIsToldOnceWhenTheWriteEnds() {
        List<String> told = new ArrayList<>();
        Fx.whileHeld(stuck, "avviso", told::add);
        stuck.complete(true);
        assertEquals(List.of("avviso"), told);
    }
}
