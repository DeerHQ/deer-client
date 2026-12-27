package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Il GC chiesto dopo un risultato pesante parte solo quando serve. */
class MemoriaRestituitaTest {
    private static final long MB = 1024L * 1024L;

    private final AtomicLong heap = new AtomicLong();
    private final AtomicInteger collections = new AtomicInteger();

    /** Un heap finto, che ogni GC riporta a {@code after}. */
    private HeapReturn heapThatShrinksTo(long after) {
        return new HeapReturn(null, heap::get, () -> false, () -> {
            collections.incrementAndGet();
            heap.set(after);
        });
    }

    @Test
    void unRisultatoNormaleNonEPesante() {
        assertFalse(HeapReturn.heavy(0, false));
        assertFalse(HeapReturn.heavy(HeapReturn.HEAVY_RESULT - 1, false));
    }

    @Test
    void ePesanteQuelloGrandeOTenutoTuttoDalDriver() {
        assertTrue(HeapReturn.heavy(HeapReturn.HEAVY_RESULT, false));
        assertTrue(HeapReturn.heavy(0, true));
    }

    @Test
    void conUnHeapPiccoloNonChiedeIlGc() {
        HeapReturn memory = heapThatShrinksTo(100 * MB);
        heap.set(HeapReturn.LARGE_HEAP - 1);
        memory.collectIfLarge();
        assertEquals(0, collections.get());
    }

    @Test
    void conUnHeapGrandeLoChiedeUnaVolta() {
        HeapReturn memory = heapThatShrinksTo(250 * MB);
        heap.set(1500 * MB);
        memory.collectIfLarge();
        memory.collectIfLarge();
        assertEquals(1, collections.get());
    }

    @Test
    void seLHeapRestaGrandePerAltriDatiNonLoRipeteFinoAUnaCrescitaVera() {
        HeapReturn memory = heapThatShrinksTo(2000 * MB);
        heap.set(2500 * MB);
        memory.collectIfLarge();
        heap.set(2900 * MB);
        memory.collectIfLarge();
        assertEquals(1, collections.get());
        heap.set(3000 * MB);
        memory.collectIfLarge();
        assertEquals(2, collections.get());
    }

    @Test
    void unaRichiestaNuovaSostituisceQuellaInAttesa() {
        try (var later = new ScheduledThreadPoolExecutor(1, Executors.defaultThreadFactory())) {
            later.setRemoveOnCancelPolicy(true);
            HeapReturn memory = new HeapReturn(later, heap::get, () -> false, collections::incrementAndGet);
            memory.schedule();
            memory.schedule();
            assertEquals(1, later.getQueue().size());
            later.shutdownNow();
        }
        assertEquals(0, collections.get());
    }

    @Test
    void mentreSiScorreIlGcAspetta() {
        AtomicBoolean moving = new AtomicBoolean(true);
        try (var later = new ScheduledThreadPoolExecutor(1, Executors.defaultThreadFactory())) {
            HeapReturn memory = new HeapReturn(later, heap::get, moving::get, collections::incrementAndGet);
            heap.set(1000 * MB);
            memory.collectIfLarge();
            assertEquals(0, collections.get());
            assertEquals(1, later.getQueue().size(), "si riguarda tra poco");
            moving.set(false);
            memory.collectIfLarge();
            assertEquals(1, collections.get());
            later.shutdownNow();
        }
    }
}
