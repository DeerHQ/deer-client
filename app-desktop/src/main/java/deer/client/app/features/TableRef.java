package deer.client.app.features;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;

/**
 * Il riferimento a una tabella: catalogo, schema e nome. Catalogo e schema
 * possono essere {@code null} per i database che non li hanno.
 *
 * @param catalog catalogo, o {@code null}
 * @param schema schema, o {@code null}
 * @param name nome della tabella
 */
public record TableRef(String catalog, String schema, String name) {

    /** Normalizza il nome: mai {@code null}. */
    public TableRef {
        name = name == null ? "" : name;
    }

    /** Il riferimento al nodo di una tabella del navigator. */
    public static TableRef of(MetaNode node) {
        return new TableRef(node.catalog(), node.schema(), node.name());
    }

    /** Lo stesso riferimento con un altro nome. */
    public TableRef withName(String newName) {
        return new TableRef(catalog, schema, newName);
    }

    /** Il nodo del navigator che corrisponde a questa tabella. */
    public MetaNode toNode() {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }
}
