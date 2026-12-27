package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;

/**
 * Cataloghi o schemi di una connessione, da scegliere negli strumenti, e le
 * tabelle di ognuno. Per i database senza schemi c'è un solo contenitore,
 * «predefinito».
 */
final class Containers {
    private Containers() {}

    /** I contenitori di primo livello, dalla cache dei metadati del profilo. */
    static CompletableFuture<List<MetaNode>> of(MetadataCache cache, DatabaseSession session) {
        try {
            return cache.roots(session.metadata()).thenApply(roots -> {
                List<MetaNode> out = roots.stream()
                        .filter(n -> n.kind() == MetaKind.CATALOG || n.kind() == MetaKind.SCHEMA).toList();
                return out.isEmpty() ? List.of(new MetaNode(MetaKind.SCHEMA, I18n.t("tools.defaultContainer"), null,
                        null, null, null, "", false)) : out;
            });
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** Catalogo e schema in cui la connessione cerca i nomi non qualificati; vuoti se il driver non li dice. */
    record Current(String catalog, String schema) {
        static CompletableFuture<Current> of(MetadataService md) {
            return md.read(c -> new Current(c.getCatalog(), c.getSchema())).exceptionally(e -> new Current(null, null));
        }

        /** Vero se il contenitore con questi nomi è quello corrente; un nome che manca va bene. */
        boolean holds(String otherCatalog, String otherSchema) {
            return (otherCatalog == null || otherCatalog.equals(catalog))
                    && (otherSchema == null || otherSchema.equals(schema));
        }
    }

    /** Il contenitore da proporre: quello corrente della connessione, o il primo dell'elenco, che non è vuoto. */
    static CompletableFuture<MetaNode> current(List<MetaNode> containers, DatabaseSession session) {
        try {
            return Current.of(session.metadata()).thenApply(current -> containers.stream()
                    .filter(n -> current.holds(n.kind() == MetaKind.CATALOG ? n.name() : n.catalog(), n.schema()))
                    .findFirst().orElse(containers.getFirst()));
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** Le tabelle di un contenitore, in ordine di nome, dalla cache dei metadati del profilo. */
    static CompletableFuture<List<MetaNode>> tables(MetadataCache cache, DatabaseSession session, MetaNode container) {
        try {
            return cache.schemaModel(session.metadata(), container.catalog(), container.schema()).thenApply(infos ->
                    infos.stream().map(i -> i.table()).sorted(java.util.Comparator.comparing(MetaNode::name,
                            String.CASE_INSENSITIVE_ORDER)).toList());
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /**
     * Il posto del contenitore che ha l'oggetto dato.
     *
     * @param selected l'oggetto, o {@code null}
     * @return il suo posto nell'elenco, o 0 se non c'è
     */
    static int indexFor(List<MetaNode> containers, MetaNode selected) {
        if (selected == null) {
            return 0;
        }
        for (int i = 0; i < containers.size(); i++) {
            MetaNode c = containers.get(i);
            boolean same = c.kind() == MetaKind.CATALOG ? c.name().equals(catalogOf(selected))
                    : c.name().equals(schemaOf(selected))
                            && (c.catalog() == null || c.catalog().equals(selected.catalog()));
            if (same) {
                return i;
            }
        }
        return 0;
    }

    private static String catalogOf(MetaNode n) {
        return n.kind() == MetaKind.CATALOG ? n.name() : n.catalog();
    }

    private static String schemaOf(MetaNode n) {
        return n.kind() == MetaKind.SCHEMA ? n.name() : n.schema();
    }

    /** Una tendina di contenitori, con il nome come testo. */
    static ComboBox<MetaNode> combo() {
        ComboBox<MetaNode> c = new ComboBox<>(FXCollections.observableArrayList());
        c.setCellFactory(l -> cell());
        c.setButtonCell(cell());
        c.setMaxWidth(Double.MAX_VALUE);
        return c;
    }

    private static ListCell<MetaNode> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(MetaNode n, boolean empty) {
                super.updateItem(n, empty);
                setText(empty || n == null ? null : n.name());
            }
        };
    }
}
