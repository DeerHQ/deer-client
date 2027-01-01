package deer.client.engine;

import deer.client.db.LockWait;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Chi blocca chi: le attese lette dal server come grafo. Un anello (deadlock) non fa girare a vuoto. */
public record WaitGraph(List<LockWait> waits) {
    /** Un nodo dell'albero delle attese: la sessione e chi aspetta lei. */
    public record Node(String session, List<Node> waiting) {}

    /** Copia le attese. */
    public WaitGraph {
        waits = List.copyOf(waits);
    }

    /** La prima attesa di questa sessione, se ne ha una. */
    public Optional<LockWait> waitOf(String session) {
        return waits.stream().filter(w -> w.waiter().equals(session)).findFirst();
    }

    /** Le sessioni ferme per colpa di questa, direttamente o in catena. */
    public Set<String> blockedBy(String session) {
        Set<String> found = new LinkedHashSet<>();
        collect(session, found);
        found.remove(session);
        return found;
    }

    private void collect(String session, Set<String> found) {
        for (LockWait w : waits) {
            if (w.blocker().equals(session) && found.add(w.waiter())) {
                collect(w.waiter(), found);
            }
        }
    }

    /** Gli alberi delle attese: in cima le sessioni che bloccano e non aspettano nessuno. */
    public List<Node> chains() {
        Set<String> roots = new LinkedHashSet<>();
        waits.stream().map(LockWait::blocker).filter(b -> waitOf(b).isEmpty()).forEach(roots::add);
        // Un anello non ha una cima: se ne sceglie una, perché si veda lo stesso.
        Set<String> seen = new LinkedHashSet<>();
        for (String root : roots) {
            seen.add(root);
            seen.addAll(blockedBy(root));
        }
        for (LockWait w : waits) {
            if (!seen.contains(w.blocker())) {
                roots.add(w.blocker());
                seen.add(w.blocker());
                seen.addAll(blockedBy(w.blocker()));
            }
        }
        return roots.stream().map(r -> node(r, new LinkedHashSet<>())).toList();
    }

    private Node node(String session, Set<String> path) {
        path.add(session);
        List<Node> children = new ArrayList<>();
        for (LockWait w : waits) {
            if (w.blocker().equals(session) && !path.contains(w.waiter())) {
                children.add(node(w.waiter(), path));
            }
        }
        path.remove(session);
        return new Node(session, children);
    }
}
