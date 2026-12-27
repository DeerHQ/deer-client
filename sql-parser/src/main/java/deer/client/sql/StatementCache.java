package deer.client.sql;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ciò che si è calcolato per le istruzioni di uno script, tenuto da
 * un'analisi all'altra con un peso massimo: è il contenitore delle cache per
 * istruzione del linter e delle variabili, con le stesse regole di
 * {@link ScriptFactsCache}. La chiave dice da che cosa dipende il valore, di
 * solito il testo dell'istruzione e il dialetto. Oltre il peso massimo,
 * stimato in byte da chi mette, escono le voci usate meno di recente. Si può
 * usare da più thread.
 *
 * @param <K> la chiave: da che cosa dipende il valore
 * @param <V> ciò che si tiene; non deve cambiare dopo che è stato messo
 */
public final class StatementCache<K, V> {
    private final long maxWeight;
    private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>(256, 0.75f, true);
    private long weight;
    private long hits;
    private long misses;

    /**
     * @param maxWeight il peso massimo, in byte stimati; zero per non tenere nulla
     */
    public StatementCache(long maxWeight) {
        if (maxWeight < 0) {
            throw new IllegalArgumentException("Peso massimo negativo: " + maxWeight);
        }
        this.maxWeight = maxWeight;
    }

    private record Entry<V>(V value, long weight) {}

    /**
     * Quanto è piena la cache e quanto è servita.
     *
     * @param hits le voci trovate
     * @param misses le voci cercate e non trovate
     * @param entries le voci tenute
     * @param weight il loro peso, in byte stimati
     */
    public record Stats(long hits, long misses, int entries, long weight) {}

    /**
     * Il valore di una chiave.
     *
     * @param key la chiave
     * @return il valore, o {@code null} se non c'è: chi lo calcola lo mette con {@link #put}
     */
    public synchronized V get(K key) {
        Entry<V> e = entries.get(key);
        if (e == null) {
            misses++;
            return null;
        }
        hits++;
        return e.value();
    }

    /**
     * Tiene un valore. Uno che da solo pesa più del massimo non si tiene.
     *
     * @param key la chiave
     * @param value il valore
     * @param bytes il peso di chiave e valore, in byte stimati
     */
    public synchronized void put(K key, V value, long bytes) {
        if (bytes > maxWeight) {
            return;
        }
        Entry<V> old = entries.put(key, new Entry<>(value, bytes));
        if (old != null) {
            weight -= old.weight();
        }
        weight += bytes;
        Iterator<Map.Entry<K, Entry<V>>> eldest = entries.entrySet().iterator();
        while (weight > maxWeight && eldest.hasNext()) {
            weight -= eldest.next().getValue().weight();
            eldest.remove();
        }
    }

    /** @return quanto è piena la cache e quanto è servita finora */
    public synchronized Stats stats() {
        return new Stats(hits, misses, entries.size(), weight);
    }

    /** Svuota la cache; i conteggi restano. */
    public synchronized void clear() {
        entries.clear();
        weight = 0;
    }
}
