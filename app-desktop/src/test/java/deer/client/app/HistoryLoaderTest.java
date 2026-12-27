package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Le letture della finestra «Cronologia», senza finestra: la pausa, il
 * database e il thread dell'interfaccia sono finti e li fa avanzare il test.
 */
class HistoryLoaderTest {

    /** Un esecutore che accoda: il test decide quando, e in che ordine, gira ogni compito. */
    private static final class Queue implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable r) {
            tasks.add(r);
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.poll().run();
            }
        }
    }

    /** La pausa che scade solo quando lo dice il test. */
    private static final class ManualPause implements HistoryLoader.Pause {
        private Runnable waiting;

        @Override
        public void restart(Runnable then) {
            waiting = then;
        }

        @Override
        public void stop() {
            waiting = null;
        }

        void elapse() {
            Runnable r = waiting;
            waiting = null;
            if (r != null) {
                r.run();
            }
        }
    }

    private final Queue background = new Queue();
    private final Queue ui = new Queue();
    private final ManualPause pause = new ManualPause();
    private final List<String> reads = new ArrayList<>();
    private final List<String> shown = new ArrayList<>();
    private final List<Throwable> errors = new ArrayList<>();
    private String filter = "";
    private SQLException failure;

    private final HistoryLoader<String> loader = new HistoryLoader<>(() -> filter, this::read, background, ui,
            pause, shown::add, errors::add);

    private String read(String text) throws SQLException {
        reads.add(text);
        if (failure != null) {
            throw failure;
        }
        return "righe per " + text;
    }

    private void type(String text) {
        filter = text;
        loader.filterChanged();
    }

    private void finish() {
        background.runAll();
        ui.runAll();
    }

    private void openAndForget() {
        loader.load();
        finish();
        reads.clear();
        shown.clear();
    }

    @Test
    void setteTastiRavvicinatiDannoUnaSolaLettura() {
        openAndForget();
        for (int i = 1; i <= "clienti".length(); i++) {
            type("clienti".substring(0, i));
            finish();
        }
        assertEquals(List.of(), reads);

        pause.elapse();
        finish();

        assertEquals(List.of("clienti"), reads);
        assertEquals(List.of("righe per clienti"), shown);
    }

    @Test
    void ilCaricamentoImmediatoNonAspettaLaPausa() {
        loader.load();
        finish();

        assertEquals(List.of(""), reads);
        assertEquals(List.of("righe per "), shown);
    }

    @Test
    void ilCaricamentoImmediatoFermaLaPausaInCorso() {
        openAndForget();
        type("ordini");

        loader.load();
        pause.elapse();
        finish();

        assertEquals(List.of("ordini"), reads);
    }

    @Test
    void unaRispostaPrecedenteInRitardoNonSovrascrive() {
        type("a");
        pause.elapse();
        background.runAll();
        Runnable late = ui.tasks.poll();
        type("ab");
        pause.elapse();
        finish();

        late.run();

        assertEquals(List.of("righe per ab"), shown);
    }

    @Test
    void unaRispostaArrivataDuranteLaPausaEGiaSuperata() {
        loader.load();
        type("a");
        finish();

        assertEquals(List.of(), shown);
    }

    @Test
    void unErroreSuperatoNonApreAvvisi() {
        failure = new SQLException("superato");
        loader.load();
        background.runAll();
        failure = null;
        type("a");
        pause.elapse();
        finish();

        assertEquals(List.of(), errors);
        assertEquals(List.of("righe per a"), shown);
    }

    @Test
    void unErroreAttualeApreUnAvviso() {
        failure = new SQLException("attuale");

        loader.load();
        finish();

        assertEquals(1, errors.size());
        assertSame(failure, errors.getFirst());
    }

    @Test
    void chiudendoDuranteLaPausaNonParteNessunaLettura() {
        openAndForget();
        type("clienti");

        loader.close();
        pause.elapse();
        finish();

        assertEquals(List.of(), reads);
    }

    @Test
    void dopoLaChiusuraNonSiLeggePiu() {
        loader.load();
        loader.close();
        type("a");
        pause.elapse();
        loader.load();
        finish();

        assertEquals(List.of(), reads);
        assertEquals(List.of(), shown);
    }

    @Test
    void unaLetturaInAttesaNonTieneInMemoriaLaFinestraChiusa() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch file = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        WeakReference<HistoryLoader<String>> closed = openAndCloseWhileReading(text -> {
            reading.countDown();
            try {
                file.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return text;
        }, r -> threads.add(Thread.ofPlatform().start(r)), reading);

        for (int i = 0; i < 100 && !closed.refersTo(null); i++) {
            System.gc();
            Thread.sleep(50);
        }
        assertTrue(closed.refersTo(null), "la lettura in attesa tiene la finestra chiusa");

        // La risposta arriva a finestra sparita: non c'è più nessuno a cui consegnarla.
        file.countDown();
        for (Thread t : threads) {
            t.join(30_000);
        }
        ui.runAll();
        assertEquals(List.of(), shown);
    }

    /** In un metodo a parte: al ritorno nessuna variabile del test tiene più chi legge. */
    private WeakReference<HistoryLoader<String>> openAndCloseWhileReading(HistoryLoader.Reader<String> reader,
            Executor background, CountDownLatch reading) throws InterruptedException {
        HistoryLoader<String> window = new HistoryLoader<>(() -> "", reader, background, ui, new ManualPause(),
                shown::add, errors::add);
        window.load();
        assertTrue(reading.await(30, TimeUnit.SECONDS), "la lettura non è partita");
        window.close();
        return new WeakReference<>(window);
    }

    @Test
    void dopoLaChiusuraLaRispostaSiIgnora() {
        loader.load();
        background.runAll();

        loader.close();
        ui.runAll();

        assertEquals(List.of(), shown);
    }

    @Test
    void dopoLaChiusuraLErroreSiIgnora() {
        failure = new SQLException("tardi");
        loader.load();
        background.runAll();

        loader.close();
        ui.runAll();

        assertEquals(List.of(), errors);
    }
}
