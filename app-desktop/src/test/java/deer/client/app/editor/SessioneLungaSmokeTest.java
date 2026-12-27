package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SessioneLungaSmokeTest {
    /** Tanti riferimenti: metterli in coda dura più del ritorno di {@code System.gc()}. */
    private static final int MANY = 200_000;

    @Test
    void dopoIlGcAspettaCheTuttiIRiferimentiLiberatiSianoInCoda() {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        List<Reference<Object>> references = new ArrayList<>(MANY);
        for (int i = 0; i < MANY; i++) {
            references.add(new WeakReference<>(new Object(), queue));
        }

        assertTrue(SessioneLungaSmoke.gcAndAwaitReferences(30_000));

        int queued = 0;
        while (queue.poll() != null) {
            queued++;
        }
        assertEquals(MANY, queued);
        Reference.reachabilityFence(references);
    }

    @Test
    void aspettaUnaSchedaTrattenutaPerPocoEPoiContinua() {
        List<Object> held = new ArrayList<>(List.of(new Object()));
        List<Reference<Object>> closed = List.of(new WeakReference<>(held.getFirst()));
        int[] checks = new int[1];
        boolean[] released = new boolean[1];

        SessioneLungaSmoke.awaitReleased(closed, () -> {
            // Il lavoro che la tiene finisce dopo il secondo controllo.
            if (++checks[0] == 3) {
                held.clear();
            }
            System.gc();
        }, () -> checks[0] >= 100, Runnable::run, () -> released[0] = closed.getFirst().refersTo(null));

        assertTrue(released[0]);
        assertEquals(3, checks[0]);
    }

    @Test
    void unaSchedaPersaDavveroRestaVivaAlloScadereDelTempo() {
        Object lost = new Object();
        List<Reference<Object>> closed = List.of(new WeakReference<>(new Object()), new WeakReference<>(lost));
        int[] checks = new int[1];
        List<Long> alive = new ArrayList<>();

        SessioneLungaSmoke.awaitReleased(closed, () -> {
            checks[0]++;
            System.gc();
        }, () -> checks[0] >= 5, Runnable::run,
                () -> alive.add(closed.stream().filter(r -> !r.refersTo(null)).count()));

        assertEquals(List.of(1L), alive);
        assertEquals(5, checks[0]);
        Reference.reachabilityFence(lost);
    }
}
