package deer.client.app.features;

import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;

/**
 * Un oggetto trovato dalla ricerca nel database.
 *
 * @param profile la connessione in cui si trova
 * @param node il nodo, come nel navigator: per una colonna {@code table()} è
 *     la sua tabella e {@code detail()} il tipo
 */
public record SearchHit(ConnectionProfile profile, MetaNode node) {

    /** Il tipo dell'oggetto. */
    public MetaKind kind() {
        return node.kind();
    }

    /** Il nome dell'oggetto. */
    public String name() {
        return node.name();
    }

    /** Il nome della connessione. */
    public String connectionName() {
        return profile.name();
    }

    /** Lo schema, o il catalogo se lo schema non c'è; vuoto se nessuno dei due. */
    public String container() {
        if (node.schema() != null && !node.schema().isEmpty()) {
            return node.catalog() == null || node.catalog().isEmpty() ? node.schema()
                    : node.catalog() + "." + node.schema();
        }
        return node.catalog() == null ? "" : node.catalog();
    }

    /** La tabella: quella della colonna, o l'oggetto stesso se è una tabella o una vista. */
    public String tableName() {
        if (node.kind() == MetaKind.COLUMN) {
            return node.table() == null ? "" : node.table();
        }
        return node.kind().hasRows() ? node.name() : "";
    }
}
