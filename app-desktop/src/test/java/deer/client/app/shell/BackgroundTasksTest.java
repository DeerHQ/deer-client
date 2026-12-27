package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class BackgroundTasksTest {

    @Test
    void unAttivitaNuovaEInCorsoConAvanzamentoIndeterminato() {
        BackgroundTasks tasks = new BackgroundTasks();
        BackgroundTasks.Task t = tasks.start("Export", null);
        assertEquals(BackgroundTasks.State.RUNNING, t.state());
        assertEquals(-1, t.progress());
        assertEquals(1, tasks.running());
        assertFalse(t.cancellable());
    }

    @Test
    void avanzamentoEdEsitoSiRegistrano() {
        BackgroundTasks tasks = new BackgroundTasks();
        BackgroundTasks.Task t = tasks.start("Import", () -> { });
        t.progress(0.5, "500 righe");
        assertEquals(0.5, t.progress());
        assertEquals("500 righe", t.message());
        t.done("1000 righe importate");
        assertEquals(BackgroundTasks.State.DONE, t.state());
        assertEquals(1.0, t.progress());
        assertEquals("1000 righe importate", t.message());
        assertEquals(0, tasks.running());
        t.progress(0.1, "tardi");
        assertEquals("1000 righe importate", t.message());
    }

    @Test
    void lErroreDiceIlMotivo() {
        BackgroundTasks tasks = new BackgroundTasks();
        BackgroundTasks.Task t = tasks.start("Confronto", null);
        t.failed(new java.util.concurrent.CompletionException(new IllegalStateException("tabella sparita")));
        assertEquals(BackgroundTasks.State.FAILED, t.state());
        assertEquals("tabella sparita", t.message());
        assertTrue(t.error() instanceof IllegalStateException);
    }

    @Test
    void annullareChiamaLAnnullamentoUnaVolta() {
        BackgroundTasks tasks = new BackgroundTasks();
        AtomicInteger cancels = new AtomicInteger();
        BackgroundTasks.Task t = tasks.start("Export", cancels::incrementAndGet);
        assertTrue(t.cancellable());
        t.cancel();
        t.cancel();
        t.done("finito");
        assertEquals(1, cancels.get());
        assertEquals(BackgroundTasks.State.CANCELLED, t.state());
    }

    @Test
    void gliAscoltatoriSentonoOgniCambiamento() {
        BackgroundTasks tasks = new BackgroundTasks();
        AtomicInteger events = new AtomicInteger();
        tasks.addListener(events::incrementAndGet);
        BackgroundTasks.Task t = tasks.start("Export", null);
        t.progress(0.2, "");
        t.done("");
        assertEquals(3, events.get());
    }

    @Test
    void quelleInCorsoVengonoPrimaEDaLePiuRecenti() {
        BackgroundTasks tasks = new BackgroundTasks();
        BackgroundTasks.Task a = tasks.start("a", null);
        BackgroundTasks.Task b = tasks.start("b", null);
        BackgroundTasks.Task c = tasks.start("c", null);
        b.done("");
        assertEquals(java.util.List.of(c, a, b), tasks.tasks());
        tasks.clearFinished();
        assertEquals(java.util.List.of(c, a), tasks.tasks());
    }

    @Test
    void leAttivitaFiniteHannoUnLimite() {
        BackgroundTasks tasks = new BackgroundTasks();
        for (int i = 0; i < BackgroundTasks.MAX_FINISHED + 20; i++) {
            tasks.start("t" + i, null).done("");
        }
        BackgroundTasks.Task running = tasks.start("in corso", null);
        assertEquals(BackgroundTasks.MAX_FINISHED + 1, tasks.tasks().size());
        assertEquals(running, tasks.tasks().getFirst());
    }

    @Test
    void unFutureSeguitoFinisceConLui() {
        BackgroundTasks tasks = new BackgroundTasks();
        CompletableFuture<String> ok = new CompletableFuture<>();
        CompletableFuture<String> ko = new CompletableFuture<>();
        tasks.track("ok", ok);
        tasks.track("ko", ko);
        assertEquals(2, tasks.running());
        ok.complete("x");
        ko.completeExceptionally(new IllegalArgumentException("no"));
        assertEquals(0, tasks.running());
        assertEquals(BackgroundTasks.State.FAILED, tasks.tasks().stream().filter(t -> t.title().equals("ko"))
                .findFirst().orElseThrow().state());
    }

    @Test
    void annullareUnAttivitaSeguitaAnnullaIlFuture() {
        BackgroundTasks tasks = new BackgroundTasks();
        CompletableFuture<String> f = new CompletableFuture<>();
        tasks.track("lungo", f);
        tasks.tasks().getFirst().cancel();
        assertTrue(f.isCancelled());
        assertEquals(BackgroundTasks.State.CANCELLED, tasks.tasks().getFirst().state());
    }
}
