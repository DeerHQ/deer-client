package deer.client.app.editor;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Voci per nome, trovate anche con un altro caso delle lettere. Il nome che
 * manca costa quanto quello che c'è: il completamento dei JOIN chiede le
 * chiavi di ogni tabella dello schema, anche quando non sono ancora arrivate.
 */
final class NameIndex<T> {
    private final Map<String, T> values = new ConcurrentHashMap<>();
    /** Il nome in minuscolo, verso il nome com'è scritto. */
    private final Map<String, String> folded = new ConcurrentHashMap<>();

    void put(String name, T value) {
        values.put(name, value);
        folded.put(name.toLowerCase(Locale.ROOT), name);
    }

    /** Toglie la voce: da qui in poi non si sa più. */
    void remove(String name) {
        values.remove(name);
        folded.remove(name.toLowerCase(Locale.ROOT), name);
    }

    /** Toglie le voci che cominciano con {@code prefix} e non sono tra quelle da tenere. */
    void keepOnly(String prefix, Set<String> kept) {
        for (String name : values.keySet()) {
            if (name.startsWith(prefix) && !kept.contains(name)) {
                remove(name);
            }
        }
    }

    /** La voce scritta uguale, altrimenti una che differisce solo per le maiuscole. */
    Optional<T> get(String name) {
        T found = values.get(name);
        if (found == null) {
            String other = folded.get(name.toLowerCase(Locale.ROOT));
            found = other == null ? null : values.get(other);
        }
        return Optional.ofNullable(found);
    }
}
