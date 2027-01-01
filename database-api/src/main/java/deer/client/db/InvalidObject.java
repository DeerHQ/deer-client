package deer.client.db;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Un oggetto che il motore segna come non valido.
 *
 * @param node l'oggetto
 * @param uses i nomi qualificati degli altri oggetti non validi da cui dipende
 */
public record InvalidObject(MetaNode node, List<String> uses) {
    /** I tipi che possono avere uno stato di validità. */
    public static final Set<MetaKind> KINDS = Set.of(MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW, MetaKind.PROCEDURE,
            MetaKind.FUNCTION, MetaKind.PACKAGE, MetaKind.TRIGGER, MetaKind.TYPE, MetaKind.SYNONYM);

    /** Copia l'elenco. */
    public InvalidObject {
        uses = List.copyOf(uses);
    }

    /** Tipo e nome qualificato: due oggetti diversi hanno due chiavi. */
    public String key() {
        return node.kind() + " " + node.qualifiedName();
    }

    /** Prima ciò che gli altri usano; in un ciclo l'ordine è quello di arrivo. */
    public static List<InvalidObject> inDependencyOrder(List<InvalidObject> objects) {
        Map<String, List<InvalidObject>> byName = new LinkedHashMap<>();
        objects.forEach(o -> byName.computeIfAbsent(o.node().qualifiedName(), k -> new ArrayList<>()).add(o));
        Map<String, InvalidObject> done = new LinkedHashMap<>();
        objects.forEach(o -> visit(o, byName, new java.util.HashSet<>(), done));
        return List.copyOf(done.values());
    }

    private static void visit(InvalidObject object, Map<String, List<InvalidObject>> byName, Set<String> path,
            Map<String, InvalidObject> done) {
        if (done.containsKey(object.key()) || !path.add(object.key())) {
            return;
        }
        for (String used : object.uses()) {
            byName.getOrDefault(used, List.of()).forEach(o -> visit(o, byName, path, done));
        }
        done.put(object.key(), object);
    }
}
