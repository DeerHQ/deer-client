package deer.client.analysis.impact;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Objects;

/**
 * Che cosa si sta per cambiare o togliere: una tabella, o una sua colonna.
 *
 * @param catalog il catalogo, anche {@code null}
 * @param schema lo schema, anche {@code null}
 * @param table la tabella
 * @param column la colonna, {@code null} per la tabella intera
 */
public record ImpactTarget(String catalog, String schema, String table, String column) {
    /** Controlla il nome della tabella. */
    public ImpactTarget {
        Objects.requireNonNull(table, "table");
        column = column == null || column.isBlank() ? null : column;
    }

    /** Il nodo della tabella. */
    public MetaNode tableNode() {
        return new MetaNode(MetaKind.TABLE, table, catalog, schema, null, null, "", false);
    }

    /** Vero per una colonna. */
    public boolean isColumn() {
        return column != null;
    }

    /** Il nome da mostrare: {@code schema.tabella} o {@code schema.tabella.colonna}. */
    public String label() {
        String t = schema == null || schema.isEmpty() ? table : schema + "." + table;
        return column == null ? t : t + "." + column;
    }
}
