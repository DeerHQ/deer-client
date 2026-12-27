package deer.client.analysis.graph;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Locale;
import java.util.Objects;

/**
 * Una tabella del grafo, per catalogo, schema e nome. Lo schema vuoto vale
 * per i database senza schemi: in MySQL e MariaDB due tabelle omonime si
 * distinguono solo per il catalogo.
 *
 * @param catalog il catalogo, {@code null} se non si sa o se il database non ne ha
 * @param schema lo schema, vuoto se il database non ne ha
 * @param name il nome
 */
public record TableKey(String catalog, String schema, String name) {
    /** Normalizza catalogo e schema mancanti. */
    public TableKey {
        catalog = catalog == null || catalog.isEmpty() ? null : catalog;
        schema = schema == null ? "" : schema;
        Objects.requireNonNull(name, "name");
    }

    /** Dal nodo del navigator. */
    public static TableKey of(MetaNode node) {
        return new TableKey(node.catalog(), node.schema(), node.name());
    }

    /** Il nodo di tabella. */
    public MetaNode node() {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema.isEmpty() ? null : schema, null, null, "", false);
    }

    /** Il nome con lo schema, se c'è. Per distinguere anche i cataloghi: {@link SchemaGraph#label}. */
    public String label() {
        return schema.isEmpty() ? name : schema + "." + name;
    }

    /** Vero se i cataloghi coincidono senza badare alle maiuscole, o se uno dei due non si sa. */
    boolean sameCatalog(TableKey other) {
        return catalog == null || other.catalog == null
                || catalog.toLowerCase(Locale.ROOT).equals(other.catalog.toLowerCase(Locale.ROOT));
    }

    /** Vero se catalogo, schema e nome coincidono senza badare alle maiuscole. */
    public boolean sameIgnoringCase(TableKey other) {
        return sameCatalog(other) && schema.toLowerCase(Locale.ROOT).equals(other.schema.toLowerCase(Locale.ROOT))
                && name.toLowerCase(Locale.ROOT).equals(other.name.toLowerCase(Locale.ROOT));
    }

    @Override
    public String toString() {
        return label();
    }
}
