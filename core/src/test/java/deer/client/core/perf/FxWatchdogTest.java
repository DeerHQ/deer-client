package deer.client.core.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FxWatchdogTest {
    private ExecutorService graphic;
    private Thread graphicThread;
    /** Quando il cane ha mandato l'ultimo compito. */
    private volatile long sentAt;
    /** Vero se quel compito è ancora in coda. */
    private volatile boolean queued;
    /** Quando il cane ha preso il primo campione dopo quel compito; 0 se non ancora. */
    private volatile long sampledAt;

    @BeforeEach
    void thread_grafico_finto() throws Exception {
        AtomicReference<Thread> t = new AtomicReference<>();
        graphic = Executors.newSingleThreadExecutor(r -> {
            Thread th = new Thread(r, "grafico finto") {
                @Override
                public StackTraceElement[] getStackTrace() {
                    StackTraceElement[] stack = super.getStackTrace();
                    if (sampledAt == 0) {
                        sampledAt = System.nanoTime();
                    }
                    return stack;
                }
            };
            t.set(th);
            return th;
        });
        graphic.submit(() -> {}).get();
        graphicThread = t.get();
    }

    @AfterEach
    void chiudi() throws Exception {
        graphic.shutdownNow();
        graphic.awaitTermination(5, TimeUnit.SECONDS);
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        PerfTrace.reset();
    }

    private static void fermo(long ms) {
        long end = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < end) {
            Thread.onSpinWait();
        }
    }

    private FxWatchdog cane(long threshold) {
        return new FxWatchdog(r -> {
            sampledAt = 0;
            sentAt = System.nanoTime();
            queued = true;
            graphic.execute(() -> {
                queued = false;
                r.run();
            });
        }, graphicThread, Duration.ofMillis(10), Duration.ofMillis(threshold));
    }

    /**
     * Il blocco simulato: un metodo di Deer Client che tiene fermo il thread. Dura {@code ms} da quando
     * c'è un compito del cane in coda e finché il cane non ha preso un campione: su una macchina carica
     * il cane si sveglia tardi, e un blocco di durata fissa potrebbe finire prima.
     *
     * @return dopo quanti ms dal compito è arrivato il primo campione
     */
    private double bloccoSimulato(long ms) {
        long limit = System.nanoTime() + 20_000_000_000L;
        while (!queued || sampledAt == 0 || System.nanoTime() - sentAt < ms * 1_000_000L) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("il cane non ha mandato un compito o preso un campione in 20 secondi");
            }
            Thread.onSpinWait();
        }
        return (sampledAt - sentAt) / 1e6;
    }

    /** Il primo blocco lungo almeno {@code ms}: uno più corto è una pausa della macchina, non il nostro. */
    private static FxWatchdog.Block visto(FxWatchdog dog, long ms) throws Exception {
        long limit = System.nanoTime() + 20_000_000_000L;
        while (System.nanoTime() < limit) {
            for (FxWatchdog.Block b : dog.blocks()) {
                if (b.millis() >= ms) {
                    return b;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("nessun blocco di almeno " + ms + " ms: " + dog.blocks());
    }

    @Test
    void un_blocco_simulato_di_80_ms_si_vede_con_durata_e_punto() throws Exception {
        long start = System.nanoTime();
        try (FxWatchdog dog = cane(50)) {
            graphic.submit(() -> bloccoSimulato(80)).get();
            FxWatchdog.Block b = visto(dog, 80);
            assertTrue(b.millis() <= (System.nanoTime() - start) / 1e6, "durata " + b.millis());
            assertTrue(b.samples() >= 1, "campioni " + b.samples());
            assertTrue(b.hotFrame().contains("bloccoSimulato"), "punto " + b.hotFrame());
            assertTrue(b.stack().stream().anyMatch(e -> e.getMethodName().equals("bloccoSimulato")));
        }
    }

    /** Prima i campioni cominciavano alla soglia, e un blocco di 55 ms restava spesso senza punto. */
    @Test
    void i_campioni_cominciano_prima_della_soglia() throws Exception {
        // Una soglia larga: il margine tra metà soglia e soglia assorbe il ritardo di una macchina carica.
        try (FxWatchdog _ = cane(1_000)) {
            double first = graphic.submit(() -> bloccoSimulato(500)).get();
            assertTrue(first >= 500 && first < 1_000, "primo campione dopo " + first + " ms");
        }
    }

    @Test
    void compiti_brevi_non_sono_blocchi() throws Exception {
        try (FxWatchdog dog = new FxWatchdog(graphic::execute, graphicThread, Duration.ofMillis(10),
                Duration.ofMillis(500))) {
            for (int i = 0; i < 20; i++) {
                graphic.submit(() -> fermo(5)).get();
                Thread.sleep(5);
            }
            Thread.sleep(50);
            assertTrue(dog.blocks().isEmpty(), "blocchi: " + dog.blocks());
        }
    }

    @Test
    void un_blocco_dice_la_fase_dell_esecuzione_in_corso() throws Exception {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        PerfTrace.mark(id, Phase.INPUT);
        PerfTrace.mark(id, Phase.FX_RETURN);
        try (FxWatchdog dog = cane(50)) {
            graphic.submit(() -> bloccoSimulato(80)).get();
            assertEquals(Phase.FX_RETURN.label(), visto(dog, 80).phase());
        }
    }

    @Test
    void il_punto_caldo_e_il_passo_di_deer_client_piu_frequente() {
        StackTraceElement a = new StackTraceElement("deer.client.app.A", "uno", "A.java", 1);
        StackTraceElement b = new StackTraceElement("deer.client.app.B", "due", "B.java", 2);
        StackTraceElement jfx = new StackTraceElement("javafx.scene.Parent", "layout", "Parent.java", 3);
        String hot = FxWatchdog.hotFrame(List.of(new StackTraceElement[] {jfx, a}, new StackTraceElement[] {b},
                new StackTraceElement[] {jfx, b, a}));
        assertEquals(b.toString(), hot);
        assertEquals(jfx.toString(), FxWatchdog.hotFrame(List.<StackTraceElement[]>of(new StackTraceElement[] {jfx})));
        assertEquals("?", FxWatchdog.hotFrame(List.of()));
    }
}
