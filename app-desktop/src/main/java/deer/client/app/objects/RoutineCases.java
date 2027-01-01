package deer.client.app.objects;

import deer.client.core.JsonFileStore;
import deer.client.db.Routines;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gli ultimi valori e i casi di prova delle routine. I valori riservati non si
 * scrivono mai: resta solo che il parametro è riservato.
 */
final class RoutineCases {
    /** Il nome sotto cui stanno gli ultimi valori usati. */
    static final String LAST = "";

    /** Il contenuto del file: per ogni routine, i casi per nome. */
    record Document(Map<String, Map<String, List<Routines.Argument>>> routines) {}

    private final JsonFileStore<Document> store;

    RoutineCases(Path file) {
        store = new JsonFileStore<>(file, Document.class);
    }

    synchronized Map<String, List<Routines.Argument>> read(String routine) throws IOException {
        return new LinkedHashMap<>(document().getOrDefault(routine, Map.of()));
    }

    synchronized void save(String routine, String name, List<Routines.Argument> arguments) throws IOException {
        Map<String, Map<String, List<Routines.Argument>>> all = document();
        List<Routines.Argument> safe = new ArrayList<>();
        for (Routines.Argument a : arguments) {
            safe.add(a.secret() ? new Routines.Argument(a.choice(), "", true) : a);
        }
        all.computeIfAbsent(routine, k -> new LinkedHashMap<>()).put(name, safe);
        store.write(new Document(all));
    }

    synchronized void delete(String routine, String name) throws IOException {
        Map<String, Map<String, List<Routines.Argument>>> all = document();
        Map<String, List<Routines.Argument>> cases = all.get(routine);
        if (cases != null && cases.remove(name) != null) {
            store.write(new Document(all));
        }
    }

    private Map<String, Map<String, List<Routines.Argument>>> document() throws IOException {
        Map<String, Map<String, List<Routines.Argument>>> out = new LinkedHashMap<>();
        store.read().map(Document::routines).ifPresent(m ->
                m.forEach((k, v) -> out.put(k, new LinkedHashMap<>(v))));
        return out;
    }
}
