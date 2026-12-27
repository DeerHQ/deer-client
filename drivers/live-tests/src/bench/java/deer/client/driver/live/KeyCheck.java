package deer.client.driver.live;

import java.util.BitSet;

/** Controlla che le chiavi lette siano 1, 2, 3 … {@code expected}: nessuna persa, ripetuta o fuori posto. */
final class KeyCheck {
    private final int expected;
    private final BitSet seen;
    private long last;
    private long repeated;
    private long unknown;
    private long outOfOrder;

    KeyCheck(int expected) {
        this.expected = expected;
        this.seen = new BitSet(expected + 1);
    }

    void add(Number key) {
        long k = key.longValue();
        if (k != last + 1) {
            outOfOrder++;
        }
        last = k;
        if (k < 1 || k > expected) {
            unknown++;
        } else if (seen.get((int) k)) {
            repeated++;
        } else {
            seen.set((int) k);
        }
    }

    long missing() {
        return expected - seen.cardinality();
    }

    long repeated() {
        return repeated;
    }

    /** Le chiavi che la tabella non ha. */
    long unknown() {
        return unknown;
    }

    /** Le righe la cui chiave non è quella dopo la precedente. */
    long outOfOrder() {
        return outOfOrder;
    }

    boolean exact() {
        return missing() == 0 && repeated == 0 && unknown == 0 && outOfOrder == 0;
    }
}
