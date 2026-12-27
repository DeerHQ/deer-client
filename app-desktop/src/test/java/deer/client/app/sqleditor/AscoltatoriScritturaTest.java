package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Chi ascolta le preferenze di scrittura è un editor: quando la scheda si
 * chiude non deve restare nulla di suo nell'elenco statico.
 */
class AscoltatoriScritturaTest {
    /** Aspetta che il GC raccolga tutti i riferimenti, al più qualche secondo. */
    private static boolean collected(List<WeakReference<Runnable>> refs) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            System.gc();
            if (refs.stream().allMatch(r -> r.get() == null)) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }

    @Test
    void gliAscoltatoriDiEditorChiusiNonRestanoInElenco() throws Exception {
        int before = WritingPreferences.listenerCount();
        List<WeakReference<Runnable>> closed = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            AtomicInteger state = new AtomicInteger(i);
            Runnable listener = state::incrementAndGet;
            WritingPreferences.addListener(listener);
            closed.add(new WeakReference<>(listener));
        }
        assertTrue(collected(closed), "gli ascoltatori senza più nessuno che li tiene vanno raccolti");

        AtomicInteger calls = new AtomicInteger();
        Runnable alive = calls::incrementAndGet;
        WritingPreferences.addListener(alive);

        int now = WritingPreferences.listenerCount();
        assertTrue(now <= before + 1, "in elenco restano " + (now - before) + " voci dopo 500 editor chiusi");
        // Il riferimento resta in uso fino a qui: l'ascoltatore vivo non va raccolto prima.
        assertEquals(0, calls.get());
        java.lang.ref.Reference.reachabilityFence(alive);
    }

    @Test
    void chiAscoltaAncoraVieneAvvisatoQuandoLePreferenzeCambiano(@TempDir Path dir) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Runnable alive = calls::incrementAndGet;
        WritingPreferences.addListener(alive);
        // Altri ascoltatori arrivano e se ne vanno: quello vivo resta.
        List<WeakReference<Runnable>> closed = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            AtomicInteger state = new AtomicInteger(i);
            Runnable listener = state::incrementAndGet;
            WritingPreferences.addListener(listener);
            closed.add(new WeakReference<>(listener));
        }
        assertTrue(collected(closed));
        WritingPreferences.addListener(new AtomicInteger()::incrementAndGet);
        try {
            WritingPreferences.save(new deer.client.app.save.WriteBehind(), dir, WritingPreferences.defaults()).get();
            assertEquals(1, calls.get());
        } finally {
            WritingPreferences.forget();
        }
        java.lang.ref.Reference.reachabilityFence(alive);
    }
}
