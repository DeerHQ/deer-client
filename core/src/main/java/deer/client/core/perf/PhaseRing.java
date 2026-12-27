package deer.client.core.perf;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Un buffer ad anello preallocato di eventi di fase. Scrivere non alloca e
 * non prende lock: chi scrive riserva una posizione con un contatore
 * atomico, riempie i campi e pubblica il numero di sequenza per ultimo.
 * Chi legge salta le posizioni che cambiano mentre le legge. Pieno, il
 * buffer sovrascrive gli eventi più vecchi.
 */
final class PhaseRing {
    private static final VarHandle SEQ = MethodHandles.arrayElementVarHandle(long[].class);

    /** Un evento letto dal buffer. */
    record Entry(long sequence, long execution, Phase phase, long nanos, long value) {}

    private final int mask;
    private final long[] sequences;
    private final long[] executions;
    private final int[] phases;
    private final long[] nanos;
    private final long[] values;
    private final AtomicLong cursor = new AtomicLong();

    PhaseRing(int capacity) {
        if (Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("La capacità deve essere una potenza di due: " + capacity);
        }
        mask = capacity - 1;
        sequences = new long[capacity];
        executions = new long[capacity];
        phases = new int[capacity];
        nanos = new long[capacity];
        values = new long[capacity];
    }

    int capacity() {
        return mask + 1;
    }

    void add(long execution, Phase phase, long time, long value) {
        long s = cursor.getAndIncrement();
        int i = (int) (s & mask);
        // Prima si segna la posizione come in scrittura, poi i campi, poi la sequenza.
        SEQ.setRelease(sequences, i, 0L);
        executions[i] = execution;
        phases[i] = phase.ordinal();
        nanos[i] = time;
        values[i] = value;
        SEQ.setRelease(sequences, i, s + 1);
    }

    /** Gli eventi ancora nel buffer, dal più vecchio. */
    List<Entry> snapshot() {
        long end = cursor.get();
        long start = Math.max(0, end - capacity());
        List<Entry> out = new ArrayList<>((int) (end - start));
        for (long s = start; s < end; s++) {
            int i = (int) (s & mask);
            long before = (long) SEQ.getAcquire(sequences, i);
            if (before != s + 1) {
                continue;
            }
            long execution = executions[i];
            int phase = phases[i];
            long time = nanos[i];
            long value = values[i];
            VarHandle.acquireFence();
            if ((long) SEQ.getAcquire(sequences, i) != before) {
                continue;
            }
            out.add(new Entry(s, execution, Phase.of(phase), time, value));
        }
        return out;
    }

    void clear() {
        long end = cursor.get();
        for (int i = 0; i < sequences.length; i++) {
            SEQ.setRelease(sequences, i, 0L);
        }
        cursor.set(end);
    }
}
