package deer.client.analysis.anonymize;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Locale;

/**
 * Una tabella del sottoinsieme, con catalogo e schema; due identificatori
 * sono uguali senza badare alle maiuscole, come le chiavi del catalogo.
 *
 * @param catalog catalogo, anche {@code null}
 * @param schema schema, anche {@code null}
 * @param name nome
 */
public record TableId(String catalog, String schema, String name) {
    /** Gli schemi vuoti diventano {@code null}. */
    public TableId {
        catalog = catalog == null || catalog.isBlank() ? null : catalog;
        schema = schema == null || schema.isBlank() ? null : schema;
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Manca il nome della tabella");
        }
    }

    /** L'identificatore di un nodo del navigator. */
    public static TableId of(MetaNode node) {
        return new TableId(node.catalog(), node.schema(), node.name());
    }

    /** Il nodo della tabella, per il catalogo e il plugin. */
    public MetaNode node() {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    /** {@code schema.nome}, o solo il nome. */
    public String qualifiedName() {
        return schema == null ? name : schema + "." + name;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TableId t && lower(name).equals(lower(t.name)) && lower(schema).equals(lower(t.schema))
                && lower(catalog).equals(lower(t.catalog));
    }

    @Override
    public int hashCode() {
        return (lower(catalog) + "\u0000" + lower(schema) + "\u0000" + lower(name)).hashCode();
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return qualifiedName();
    }
}
