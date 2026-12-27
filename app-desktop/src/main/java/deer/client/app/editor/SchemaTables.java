package deer.client.app.editor;

import deer.client.sqltools.TableRef;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Le tabelle di ogni schema del completamento, intere o per ora con i soli nomi. */
final class SchemaTables {
    private final Map<String, List<TableRef>> tables = new ConcurrentHashMap<>();
    private final Set<String> namesOnly = ConcurrentHashMap.newKeySet();

    /**
     * I nomi arrivati prima del resto. Prendono il posto di altri soli nomi,
     * più vecchi, ma non di uno schema con i dati interi. Gli stessi nomi di
     * prima non contano: una rilettura non fa rifare l'analisi per nulla.
     *
     * @return vero se sono stati presi
     */
    boolean publishNames(String schema, List<TableRef> names) {
        if (tables.containsKey(schema) && (!namesOnly.contains(schema) || tables.get(schema).equals(names))) {
            return false;
        }
        namesOnly.add(schema);
        tables.put(schema, names);
        return true;
    }

    /** Lo schema letto per intero. */
    void publish(String schema, List<TableRef> all) {
        namesOnly.remove(schema);
        tables.put(schema, all);
    }

    /** Le tabelle dello schema, o null se non ci sono. */
    List<TableRef> get(String schema) {
        return tables.get(schema);
    }

    boolean namesOnly(String schema) {
        return namesOnly.contains(schema);
    }

    List<String> schemas() {
        return List.copyOf(tables.keySet());
    }
}
