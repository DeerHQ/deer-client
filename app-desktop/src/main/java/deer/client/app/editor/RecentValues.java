package deer.client.app.editor;

import deer.client.engine.ValueFormatter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * I valori interi già riletti, per non rileggerli tornando sulla cella. Oltre
 * {@link #MAX_BYTES} escono quelli guardati da più tempo: scorrendo una colonna
 * di PDF non restano tutti in memoria. L'ultimo resta sempre, anche da solo
 * oltre il limite.
 */
final class RecentValues<K> {
    static final long MAX_BYTES = 64L << 20;

    private final Map<K, Object> values = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;

    boolean containsKey(K key) {
        return values.containsKey(key);
    }

    Object get(K key) {
        return values.get(key);
    }

    void put(K key, Object value) {
        bytes += size(value) - size(values.put(key, value));
        Iterator<Object> oldest = values.values().iterator();
        while (bytes > MAX_BYTES && values.size() > 1) {
            bytes -= size(oldest.next());
            oldest.remove();
        }
    }

    void clear() {
        values.clear();
        bytes = 0;
    }

    private static long size(Object value) {
        return switch (value) {
            case ValueFormatter.Binary b -> b.head().length;
            case String s -> 2L * s.length();
            case null, default -> 0;
        };
    }
}
