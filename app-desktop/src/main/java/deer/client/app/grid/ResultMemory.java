package deer.client.app.grid;

import java.util.List;

/**
 * Quanta memoria occupano, a stima, le righe di un risultato tenute dalla
 * griglia, e il limite oltre il quale la griglia smette di caricarne altre
 * da sola.
 *
 * <p>La stima somma, valore per valore, lo spazio che l'oggetto occupa nella
 * JVM: è un ordine di grandezza, non una misura. Conta le righe che la
 * griglia tiene, non la memoria che il driver usa per conto suo.
 *
 * <p>Raggiunto il limite, {@link #exceeded()} è vero finché chi guarda non
 * sceglie «carica comunque» ({@link #allowMore()}): allora il risultato può
 * crescere di un altro limite intero, poi si chiede di nuovo.
 *
 * <p>Non è sincronizzata: una griglia la usa dal suo thread.
 */
public final class ResultMemory {
    /** Il limite predefinito, in MB. */
    public static final int DEFAULT_LIMIT_MB = 256;
    /** Il limite più grande che si può scegliere, in MB. */
    public static final int MAX_LIMIT_MB = 65_536;
    private static final long MB = 1024L * 1024L;

    /** Il limite scelto nelle preferenze, per i risultati che si mostrano da qui in poi. */
    private static volatile int defaultLimitMb = DEFAULT_LIMIT_MB;

    private final long limit;
    private long allowed;
    private long bytes;

    /**
     * @param limitMb il limite in MB; 0 o meno per nessun limite
     */
    public ResultMemory(int limitMb) {
        this.limit = limitMb <= 0 ? 0 : Math.min(limitMb, MAX_LIMIT_MB) * MB;
        this.allowed = limit;
    }

    /** Con il limite delle preferenze ({@link #setDefaultLimitMb}). */
    public ResultMemory() {
        this(defaultLimitMb);
    }

    /**
     * Il limite che vale per i risultati mostrati da adesso: lo imposta chi
     * legge le preferenze.
     *
     * @param mb il limite in MB; 0 per nessun limite
     */
    public static void setDefaultLimitMb(int mb) {
        defaultLimitMb = Math.max(0, Math.min(mb, MAX_LIMIT_MB));
    }

    /** Il limite delle preferenze, in MB; 0 se non c'è. */
    public static int defaultLimitMb() {
        return defaultLimitMb;
    }

    /** Un risultato nuovo: la stima riparte da zero e il limite torna quello iniziale. */
    public void reset() {
        bytes = 0;
        allowed = limit;
    }

    /** Aggiunge alla stima le righe appena caricate. */
    public void add(List<? extends List<Object>> rows) {
        bytes += estimate(rows);
    }

    /** La memoria stimata delle righe caricate, in byte. */
    public long bytes() {
        return bytes;
    }

    /** La memoria stimata delle righe caricate, in MB, arrotondata per eccesso. */
    public long megabytes() {
        return (bytes + MB - 1) / MB;
    }

    /** Il limite scelto, in MB; 0 se non c'è. */
    public long limitMegabytes() {
        return limit / MB;
    }

    /** Vero se le righe caricate hanno raggiunto il limite e nessuno ha ancora detto «carica comunque». */
    public boolean exceeded() {
        return limit > 0 && bytes >= allowed;
    }

    /** «Carica comunque»: il risultato può crescere di un altro limite intero oltre quello che occupa adesso. */
    public void allowMore() {
        if (limit > 0) {
            allowed = bytes + limit;
        }
    }

    /** La memoria stimata di alcune righe, in byte. */
    public static long estimate(List<? extends List<Object>> rows) {
        long total = 0;
        for (List<Object> row : rows) {
            total += estimateRow(row);
        }
        return total;
    }

    /** La memoria stimata di una riga: la lista, i riferimenti e i valori. */
    public static long estimateRow(List<Object> row) {
        if (row == null) {
            return 0;
        }
        // La lista, il suo array, un riferimento per valore e il posto della riga nella lista della griglia.
        long total = 48 + 8L * row.size();
        for (Object value : row) {
            total += estimateValue(value);
        }
        return total;
    }

    /** La memoria stimata di un valore di una cella. */
    static long estimateValue(Object value) {
        return switch (value) {
            case null -> 0;
            case String s -> 40 + (long) s.length() * (latin(s) ? 1 : 2);
            case byte[] b -> 16 + b.length;
            case Integer i -> 16;
            case Long l -> 24;
            case Double d -> 24;
            case Boolean b -> 0;
            case java.math.BigDecimal d -> 40 + (d.precision() > 18 ? 48 + d.precision() / 2 : 0);
            case java.math.BigInteger i -> 48 + i.bitLength() / 8;
            case Number n -> 24;
            case java.util.Date d -> 32;
            case java.time.temporal.Temporal t -> 48;
            case List<?> l -> 48 + l.stream().mapToLong(ResultMemory::estimateValue).sum() + 8L * l.size();
            default -> 48;
        };
    }

    /** Vero se la stringa, a campione, sta in un byte per carattere. */
    private static boolean latin(String s) {
        int n = Math.min(s.length(), 64);
        for (int i = 0; i < n; i++) {
            if (s.charAt(i) > 0xFF) {
                return false;
            }
        }
        return true;
    }
}
