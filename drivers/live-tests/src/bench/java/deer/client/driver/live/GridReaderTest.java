package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.grid.ResultMemory;
import deer.client.app.grid.ResultPager;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** La regola di prelettura e il conto delle attese del banco, con un tempo finto e senza database. */
class GridReaderTest {
    private static final long MS = 1_000_000L;

    private record Event(long at, long order, Runnable run) {}

    /** Il tempo avanza solo quando il lettore aspetta: ogni prova è esatta e immediata. */
    private static final class FakeUi implements GridReader.UiLoop {
        private final PriorityQueue<Event> events =
                new PriorityQueue<>(Comparator.comparingLong(Event::at).thenComparingLong(Event::order));
        private long now;
        private long order;

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void execute(Runnable task) {
            events.add(new Event(now, order++, task));
        }

        void later(long nanos, Runnable task) {
            events.add(new Event(now + nanos, order++, task));
        }

        @Override
        public boolean await(long deadline) {
            Event next = events.peek();
            if (next == null || next.at() > deadline) {
                now = Math.max(now, deadline);
                return false;
            }
            events.remove();
            now = Math.max(now, next.at());
            next.run().run();
            return true;
        }
    }

    /** Un risultato di {@code total} righe le cui pagine arrivano dopo {@code delay} nanosecondi. */
    private static final class FakePages implements ResultPager.Source {
        private final FakeUi ui;
        private final int total;
        private final long delay;
        private int given;
        private final List<Long> askedAt = new ArrayList<>();
        private boolean closed;

        FakePages(FakeUi ui, int total, long delay) {
            this.ui = ui;
            this.total = total;
            this.delay = delay;
        }

        ExecutionResult.Rows page(int rows) {
            List<List<Object>> out = new ArrayList<>();
            for (int i = 0; i < rows && given < total; i++) {
                out.add(List.of(++given));
            }
            return new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ZERO, List.of(), List.of(), out,
                    given < total);
        }

        @Override
        public CompletableFuture<ExecutionResult.Rows> next(int rows) {
            askedAt.add(ui.nanoTime());
            CompletableFuture<ExecutionResult.Rows> f = new CompletableFuture<>();
            ui.later(delay, () -> f.complete(page(rows)));
            return f;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static GridReader reader(FakeUi ui, int limitMb, double speed, List<Integer> ids) {
        return new GridReader(ui, new ResultMemory(limitMb), speed, 60_000 * MS,
                p -> p.rows().forEach(r -> ids.add((Integer) r.getFirst())));
    }

    @Test
    void chi_salta_in_fondo_aspetta_tutto_il_tempo_di_ogni_pagina() throws Exception {
        FakeUi ui = new FakeUi();
        FakePages pages = new FakePages(ui, 1_000, 30 * MS);
        List<Integer> ids = new ArrayList<>();
        var out = reader(ui, 0, 0, ids).read(pages.page(200), pages);
        assertEquals(List.of(30 * MS, 30 * MS, 30 * MS, 30 * MS), out.waits);
        assertEquals(1_000, out.rows);
        assertEquals(java.util.stream.IntStream.rangeClosed(1, 1_000).boxed().toList(), ids);
        assertTrue(pages.closed);
    }

    @Test
    void la_pagina_si_chiede_a_tre_quarti_e_l_attesa_e_solo_cio_che_avanza() throws Exception {
        FakeUi ui = new FakeUi();
        // 1.000 righe al secondo: da 40 a 150 in 110 ms, altre 50 righe (50 ms) fino in fondo.
        FakePages pages = new FakePages(ui, 400, 80 * MS);
        var out = reader(ui, 0, 1_000, new ArrayList<>()).read(pages.page(200), pages);
        assertEquals(List.of(110 * MS), pages.askedAt);
        assertEquals(List.of(30 * MS), out.waits);
    }

    @Test
    void una_pagina_arrivata_prima_della_fine_non_fa_aspettare() throws Exception {
        FakeUi ui = new FakeUi();
        FakePages pages = new FakePages(ui, 2_000, 20 * MS);
        var out = reader(ui, 0, 1_000, new ArrayList<>()).read(pages.page(200), pages);
        assertEquals(9, out.waits.size());
        assertEquals(0, out.waits.stream().mapToLong(Long::longValue).max().orElseThrow());
        // La seconda parte ai tre quarti di 400 righe, non appena arriva la prima.
        assertEquals(260 * MS, pages.askedAt.get(1));
    }

    @Test
    void al_limite_di_memoria_la_prelettura_si_ferma_e_si_continua_solo_dal_fondo() throws Exception {
        FakeUi ui = new FakeUi();
        // Ogni riga pesa 72 byte a stima: 1 MB sta in 14.564 righe, cioè alla pagina che porta a 14.600.
        FakePages pages = new FakePages(ui, 20_000, 10 * MS);
        var out = reader(ui, 1, 10_000, new ArrayList<>()).read(pages.page(200), pages);
        assertEquals(20_000, out.rows);
        assertEquals(List.of(14_600L), out.limitAt);
        // Senza prelettura l'utente in fondo aspetta la pagina intera.
        assertEquals(1, out.waitsAtLimit.size());
        // Il momento in cui è in fondo viene da una divisione: un microsecondo di tolleranza.
        assertEquals(10.0 * MS, out.waitsAtLimit.getFirst(), 1_000);
        assertTrue(out.waits.contains(out.waitsAtLimit.getFirst()));
    }

    @Test
    void una_pagina_fallita_ferma_lo_scorrimento_e_dice_a_che_riga() {
        FakeUi ui = new FakeUi();
        FakePages pages = new FakePages(ui, 1_000, 0);
        ResultPager.Source broken = rows -> CompletableFuture.failedFuture(new IllegalStateException("caduta"));
        GridReader r = reader(ui, 0, 0, new ArrayList<>());
        var e = assertThrows(IllegalStateException.class, () -> r.read(pages.page(200), broken));
        assertTrue(e.getMessage().contains("200 righe") && e.getMessage().contains("caduta"), e.getMessage());
        assertEquals(200, r.soFar().rows);
    }

    @Test
    void una_pagina_che_non_arriva_mai_non_blocca_il_banco() {
        FakeUi ui = new FakeUi();
        FakePages pages = new FakePages(ui, 1_000, 0);
        ResultPager.Source silent = rows -> new CompletableFuture<>();
        var e = assertThrows(IllegalStateException.class,
                () -> reader(ui, 0, 0, new ArrayList<>()).read(pages.page(200), silent));
        assertTrue(e.getMessage().startsWith("nessuna pagina in 60 secondi"), e.getMessage());
    }

    @Test
    void le_chiavi_perse_doppie_e_fuori_ordine_si_contano() {
        KeyCheck good = new KeyCheck(5);
        List.of(1, 2, 3, 4, 5).forEach(good::add);
        assertTrue(good.exact());
        KeyCheck bad = new KeyCheck(5);
        List.of(1, 3, 3, 2, 9).forEach(bad::add);
        assertFalse(bad.exact());
        assertEquals(2, bad.missing()); // 4 e 5
        assertEquals(1, bad.repeated()); // il secondo 3
        assertEquals(1, bad.unknown()); // 9
        assertTrue(bad.outOfOrder() > 0);
    }
}
