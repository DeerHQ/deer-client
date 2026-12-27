package deer.client.app.grid;

import deer.client.db.MetaNode;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * Avvisa chi mostra le righe di una tabella quando un altro comando ne ha
 * aggiunte, per esempio un'importazione. Si usa solo dal thread
 * dell'interfaccia. Chi ascolta si toglie quando la sua scheda si chiude:
 * l'elenco vive quanto l'app.
 */
public final class TableChanges {
    private static final List<BiConsumer<String, MetaNode>> LISTENERS = new CopyOnWriteArrayList<>();

    private TableChanges() {}

    /** @param listener riceve l'identificatore della connessione e la tabella */
    public static void addListener(BiConsumer<String, MetaNode> listener) {
        LISTENERS.add(listener);
    }

    public static void removeListener(BiConsumer<String, MetaNode> listener) {
        LISTENERS.remove(listener);
    }

    /** Le righe della tabella sono cambiate. */
    public static void changed(String profileId, MetaNode table) {
        LISTENERS.forEach(l -> l.accept(profileId, table));
    }

    /** Vero se i due nodi sono la stessa tabella: il catalogo conta solo se lo dicono tutti e due. */
    public static boolean same(MetaNode a, MetaNode b) {
        return a.name().equals(b.name()) && Objects.equals(a.schema(), b.schema())
                && (a.catalog() == null || b.catalog() == null || a.catalog().equals(b.catalog()));
    }
}
