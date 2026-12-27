package deer.client.db.nosql;

import java.util.Map;

/**
 * Una modifica a una chiave, chiesta da un editor. Il dialetto la traduce nel
 * comando del motore ({@link KeyValueDialect#render}), che l'interfaccia
 * mostra e fa confermare prima di eseguirla.
 */
public sealed interface KeyEdit {

    String key();

    record SetText(String key, String value) implements KeyEdit {}

    record HashPut(String key, String field, String value) implements KeyEdit {}

    record HashRemove(String key, String field) implements KeyEdit {}

    /** Aggiunge in testa ({@code head}) o in coda. */
    record ListPush(String key, String value, boolean head) implements KeyEdit {}

    record ListSet(String key, long index, String value) implements KeyEdit {}

    /** Toglie la voce alla posizione indicata, se ha ancora il valore visto. */
    record ListRemove(String key, long index, String value) implements KeyEdit {}

    record SetAdd(String key, String member) implements KeyEdit {}

    record SetRemove(String key, String member) implements KeyEdit {}

    record ZAdd(String key, String member, double score) implements KeyEdit {}

    record ZRemove(String key, String member) implements KeyEdit {}

    record StreamAdd(String key, Map<String, String> fields) implements KeyEdit {
        public StreamAdd {
            fields = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fields));
        }
    }

    record StreamRemove(String key, String id) implements KeyEdit {}

    /** Scadenza tra {@code seconds} secondi; negativo: toglie la scadenza. */
    record Expire(String key, long seconds) implements KeyEdit {}

    record Delete(String key) implements KeyEdit {}

    record Rename(String key, String newKey) implements KeyEdit {}
}
