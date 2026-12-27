package deer.client.app.features;

import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import java.util.List;

/**
 * Un indice come lo vuole il progettista di tabelle.
 *
 * @param name nome dell'indice
 * @param unique vero se impone valori distinti
 * @param columns colonne nell'ordine dell'indice
 * @param detail ciò che l'indice letto dal database ha in più, per esempio la condizione; {@code null} se non
 *     si sa
 */
public record IndexSpec(String name, boolean unique, List<String> columns, IndexDetail detail) {

    /** Copia la lista e normalizza il nome; un dettaglio che non dice niente è come non averlo. */
    public IndexSpec {
        name = name == null ? "" : name.strip();
        columns = List.copyOf(columns);
        detail = detail == null || detail.plain() ? null : detail;
    }

    /** Un indice di sole colonne. */
    public IndexSpec(String name, boolean unique, List<String> columns) {
        this(name, unique, columns, null);
    }

    /** L'indice letto dal catalogo. */
    static IndexSpec of(IndexDef index) {
        return new IndexSpec(index.name(), index.unique(), index.columns(), index.detail());
    }

    /** L'indice da scrivere nell'istruzione. */
    IndexDef toDef() {
        return new IndexDef(name, unique, columns, detail);
    }

    /** Lo stesso indice con altri nomi delle colonne. */
    IndexSpec withColumns(List<String> newColumns) {
        return new IndexSpec(name, unique, newColumns, detail);
    }

    /** Lo stesso indice per un'altra copia dello schema: vedi {@link IndexDetail#moved}. */
    IndexSpec moved(String fromSchema, String toSchema) {
        return detail == null ? this : new IndexSpec(name, unique, columns, detail.moved(fromSchema, toSchema));
    }
}
