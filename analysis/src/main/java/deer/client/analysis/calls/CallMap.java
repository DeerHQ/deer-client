package deer.client.analysis.calls;

import deer.client.db.DependencyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** La logica della mappa delle chiamate: dalle righe del catalogo agli oggetti, un livello alla volta. */
public final class CallMap {
    private CallMap() {}

    /**
     * Gli oggetti che potrebbero diventare non validi.
     *
     * @param objects chi usa l'oggetto, anche attraverso altri, dai più vicini
     * @param truncated vero se l'elenco si è fermato al limite
     */
    public record Users(List<MetaNode> objects, boolean truncated) {}

    /** Il tipo di oggetto da quello che il catalogo scrive; {@link MetaKind#OTHER} se non si sa aprire. */
    public static MetaKind kind(String type) {
        return switch (type == null ? "" : type.strip().toUpperCase(Locale.ROOT)) {
            case "TABLE", "BASE TABLE", "FOREIGN TABLE" -> MetaKind.TABLE;
            case "VIEW" -> MetaKind.VIEW;
            case "MATERIALIZED VIEW" -> MetaKind.MATERIALIZED_VIEW;
            case "PROCEDURE" -> MetaKind.PROCEDURE;
            case "FUNCTION" -> MetaKind.FUNCTION;
            case "PACKAGE", "PACKAGE BODY" -> MetaKind.PACKAGE;
            case "TRIGGER" -> MetaKind.TRIGGER;
            case "SYNONYM" -> MetaKind.SYNONYM;
            case "SEQUENCE" -> MetaKind.SEQUENCE;
            case "TYPE", "TYPE BODY" -> MetaKind.TYPE;
            default -> MetaKind.OTHER;
        };
    }

    /** L'oggetto di una dipendenza di {@code origin}, nello schema che il catalogo dice. */
    public static MetaNode node(DependencyDef d, MetaNode origin) {
        MetaNode at = origin.otherTable(d.schema(), d.name());
        return new MetaNode(kind(d.type()), d.name(), at.catalog(), at.schema(), null, null, "", false);
    }

    /** Due nodi con la stessa chiave sono lo stesso oggetto: serve a fermare i cicli. */
    public static String key(MetaNode n) {
        return n.kind() + "\u0000" + n.catalog() + "\u0000" + n.schema() + "\u0000" + n.name();
    }

    /**
     * Gli oggetti a un passo da {@code origin}, senza doppioni.
     *
     * @param users vero per chi lo usa, falso per ciò che esso usa
     */
    public static List<MetaNode> neighbours(MetaNode origin, List<DependencyDef> dependencies, boolean users) {
        Map<String, MetaNode> out = new LinkedHashMap<>();
        for (DependencyDef d : dependencies) {
            if (d.usedBy() != users || d.name() == null) {
                continue;
            }
            MetaNode n = node(d, origin);
            // Il corpo di un package dipende dalla sua specifica: non è una chiamata.
            if (n.kind() == MetaKind.PACKAGE && key(n).equals(key(origin))) {
                continue;
            }
            out.putIfAbsent(key(n), n);
        }
        return List.copyOf(out.values());
    }

    /**
     * Chi usa {@code root}, direttamente o attraverso altri: una lettura alla volta, fino a {@code limit} oggetti.
     */
    public static CompletableFuture<Users> users(MetaNode root,
            Function<MetaNode, CompletableFuture<List<DependencyDef>>> read, int limit) {
        Map<String, MetaNode> found = new LinkedHashMap<>();
        found.put(key(root), root);
        ArrayDeque<MetaNode> queue = new ArrayDeque<>();
        queue.add(root);
        return walk(queue, found, read, limit).thenApply(truncated -> {
            List<MetaNode> objects = new ArrayList<>(found.values());
            objects.removeFirst();
            return new Users(List.copyOf(objects), truncated);
        });
    }

    private static CompletableFuture<Boolean> walk(ArrayDeque<MetaNode> queue, Map<String, MetaNode> found,
            Function<MetaNode, CompletableFuture<List<DependencyDef>>> read, int limit) {
        MetaNode next = queue.poll();
        if (next == null) {
            return CompletableFuture.completedFuture(false);
        }
        return read.apply(next).thenComposeAsync(dependencies -> {
            for (MetaNode n : neighbours(next, dependencies, true)) {
                if (found.containsKey(key(n))) {
                    continue;
                }
                if (found.size() > limit) {
                    return CompletableFuture.completedFuture(true);
                }
                found.put(key(n), n);
                queue.add(n);
            }
            return walk(queue, found, read, limit);
        });
    }
}
