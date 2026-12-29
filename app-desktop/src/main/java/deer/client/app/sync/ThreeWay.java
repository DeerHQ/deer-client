package deer.client.app.sync;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Unisce ciò che si è appena letto da un file con ciò che l'utente ha
 * cambiato mentre il file si leggeva. {@code before} è la memoria
 * quando la lettura è stata chiesta, {@code now} quella di adesso: dove sono
 * diverse la modifica dell'utente vince, tutto il resto viene dal file.
 */
public final class ThreeWay {
    private ThreeWay() {}

    /** Un valore solo. */
    static <T> T pick(T before, T now, T read) {
        return Objects.equals(before, now) ? read : now;
    }

    /** Una mappa, chiave per chiave: anche una voce tolta dall'utente resta tolta. */
    static <K, V> Map<K, V> map(Map<K, V> before, Map<K, V> now, Map<K, V> read) {
        Map<K, V> out = new LinkedHashMap<>();
        read.forEach((key, value) -> keep(out, key, pick(before.get(key), now.get(key), value)));
        now.forEach((key, value) -> {
            if (!read.containsKey(key)) {
                keep(out, key, pick(before.get(key), value, null));
            }
        });
        return out;
    }

    /** Un elenco di elementi con una chiave, nell'ordine del file; quelli nuovi dell'utente in fondo. */
    public static <K, V> List<V> list(List<V> before, List<V> now, List<V> read, Function<V, K> key) {
        return now.equals(before) ? read
                : List.copyOf(map(byKey(before, key), byKey(now, key), byKey(read, key)).values());
    }

    private static <K, V> void keep(Map<K, V> out, K key, V value) {
        if (value != null) {
            out.put(key, value);
        }
    }

    private static <K, V> Map<K, V> byKey(List<V> list, Function<V, K> key) {
        Map<K, V> out = new LinkedHashMap<>();
        list.forEach(v -> out.putIfAbsent(key.apply(v), v));
        return out;
    }
}
