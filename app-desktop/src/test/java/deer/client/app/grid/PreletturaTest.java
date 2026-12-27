package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/**
 * Le pagine successive di un risultato: una richiesta in volo alla volta,
 * niente dopo che il risultato è stato sostituito, nessuna riga persa o
 * ripetuta ai bordi delle pagine.
 */
class PreletturaTest {
    private static final List<ColumnInfo> COLUMNS = List.of(new ColumnInfo("id", "int", java.sql.Types.INTEGER));

    /** Una sorgente che risponde solo quando il test lo dice. */
    private static final class Pages implements ResultPager.Source {
        final int total;
        int next;
        final List<CompletableFuture<ExecutionResult.Rows>> pending = new ArrayList<>();
        final List<Integer> asked = new ArrayList<>();
        int closed;

        Pages(int first, int total) {
            this.next = first;
            this.total = total;
        }

        @Override
        public CompletableFuture<ExecutionResult.Rows> next(int rows) {
            asked.add(rows);
            CompletableFuture<ExecutionResult.Rows> page = new CompletableFuture<>();
            pending.add(page);
            return page;
        }

        /** Fa arrivare la pagina chiesta per prima tra quelle in attesa. */
        void answer() {
            int rows = asked.get(asked.size() - pending.size());
            List<List<Object>> out = new ArrayList<>();
            for (int i = next; i < Math.min(total, next + rows); i++) {
                out.add(Arrays.asList((Object) (i + 1)));
            }
            next += out.size();
            pending.removeFirst().complete(new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ZERO, List.of(),
                    COLUMNS, out, next < total));
        }

        @Override
        public void close() {
            closed++;
        }
    }

    /** Il thread dell'interfaccia del test: una coda che il test svuota quando vuole. */
    private final Queue<Runnable> ui = new ArrayDeque<>();
    private final List<Object> shown = new ArrayList<>();
    private final List<Throwable> errors = new ArrayList<>();
    private boolean more = true;

    private ResultPager pager(ResultPager.Source source) {
        return new ResultPager(source, ui::add, page -> {
            page.rows().forEach(r -> shown.add(r.getFirst()));
            more = page.hasMore();
        }, errors::add);
    }

    private void drain() {
        while (!ui.isEmpty()) {
            ui.remove().run();
        }
    }

    @Test
    void unaSolaRichiestaInVoloPerRisultato() {
        Pages pages = new Pages(200, 1000);
        ResultPager pager = pager(pages);
        assertTrue(pager.request(200));
        assertTrue(pager.inFlight());
        // Chi scorre in fretta chiede ancora, molte volte, prima che la pagina arrivi.
        for (int i = 0; i < 50; i++) {
            assertFalse(pager.request(200), "una seconda richiesta non parte finché la prima è in volo");
        }
        assertEquals(1, pages.asked.size());
        pages.answer();
        assertTrue(pager.inFlight(), "la pagina è arrivata ma l'interfaccia non l'ha ancora presa");
        assertFalse(pager.request(200));
        drain();
        assertFalse(pager.inFlight());
        assertEquals(200, shown.size());
        assertTrue(pager.request(200), "arrivata la pagina, la prossima può partire");
        assertEquals(2, pages.asked.size());
        assertEquals(2, pager.requests());
    }

    @Test
    void lePagineChiesteUnaAllaVoltaNonPerdonoENonRipetonoRighe() {
        for (int[] c : new int[][] {{201, 200}, {399, 200}, {400, 200}, {401, 200}, {5000, 200}, {1001, 500},
                {12, 1}}) {
            int total = c[0];
            int size = c[1];
            shown.clear();
            more = true;
            for (int i = 1; i <= size; i++) {
                shown.add(i);
            }
            Pages pages = new Pages(size, total);
            ResultPager pager = pager(pages);
            while (more) {
                assertTrue(pager.request(size));
                pager.request(size);
                pages.answer();
                drain();
            }
            List<Object> expected = new ArrayList<>();
            for (int i = 1; i <= total; i++) {
                expected.add(i);
            }
            assertEquals(expected, shown, total + " righe a pagine da " + size);
            assertEquals((total - 1) / size, pages.asked.size(), "nessuna richiesta in più");
        }
    }

    @Test
    void unRisultatoSostituitoButtaLaPaginaInVoloEChiudeIlCursore() {
        Pages pages = new Pages(200, 1000);
        ResultPager pager = pager(pages);
        assertTrue(pager.request(200));
        pager.cancel();
        assertTrue(pager.cancelled());
        assertEquals(1, pages.closed, "la sorgente chiude il cursore");
        pages.answer();
        drain();
        assertTrue(shown.isEmpty(), "la pagina del risultato di prima non si mostra");
        assertTrue(errors.isEmpty());
        assertFalse(pager.request(200), "dopo la sostituzione non parte più niente");
        assertEquals(1, pages.asked.size());
        pager.cancel();
        assertEquals(1, pages.closed, "il cursore si chiude una volta sola");
    }

    @Test
    void laSostituzioneArrivaAnchePrimaCheLInterfacciaPrendaLaPagina() {
        Pages pages = new Pages(200, 1000);
        ResultPager pager = pager(pages);
        pager.request(200);
        pages.answer();
        // La pagina è già arrivata e aspetta il thread dell'interfaccia: il risultato cambia adesso.
        pager.cancel();
        drain();
        assertTrue(shown.isEmpty());
    }

    @Test
    void unErroreArrivaAChiMostraETogliLaRichiestaInVolo() {
        Pages pages = new Pages(200, 1000);
        ResultPager pager = pager(pages);
        pager.request(200);
        pages.pending.getFirst().completeExceptionally(new CompletionException(new IllegalStateException("rete")));
        drain();
        assertEquals(1, errors.size());
        assertInstanceOf(IllegalStateException.class, errors.getFirst(), "senza l'involucro del future");
        assertFalse(pager.inFlight());
        pager.cancel();
        pager.request(200);
        assertEquals(1, pages.asked.size());
    }

    @Test
    void unaSorgenteCheFallisceSubitoNonLasciaLaRichiestaInVolo() {
        ResultPager pager = pager(rows -> {
            throw new IllegalStateException("chiusa");
        });
        assertTrue(pager.request(200));
        drain();
        assertFalse(pager.inFlight());
        assertEquals(1, errors.size());
    }
}
