package deer.client.analysis.lineage;

import java.util.Objects;

/**
 * Una colonna nel grafo del lineage, o un oggetto intero: una vista di cui
 * la colonna decide le righe, uno script o una procedura che la legge.
 * Le maiuscole contano: una tabella può avere {@code prezzo} e {@code "Prezzo"}. Chi costruisce
 * il grafo scrive ogni nome come sta nel catalogo ({@link Lineage}).
 *
 * @param schema lo schema; vuoto per quello in cui si lavora
 * @param object la tabella, la vista, la procedura o il percorso dello script
 * @param column la colonna; vuota per l'oggetto intero
 */
public record ColumnKey(String schema, String object, String column) {
    /** Normalizza i testi mancanti. */
    public ColumnKey {
        schema = schema == null ? "" : schema;
        Objects.requireNonNull(object, "object");
        column = column == null ? "" : column;
    }

    /**
     * Vero se indica l'oggetto intero.
     *
     * @return vero senza colonna
     */
    public boolean wholeObject() {
        return column.isEmpty();
    }

    /**
     * Il nome dell'oggetto con lo schema, se c'è.
     *
     * @return {@code schema.oggetto} o {@code oggetto}
     */
    public String objectLabel() {
        return schema.isEmpty() ? object : schema + "." + object;
    }

    /**
     * Il nome da mostrare.
     *
     * @return {@code oggetto.colonna}, o l'oggetto da solo
     */
    public String label() {
        return column.isEmpty() ? objectLabel() : objectLabel() + "." + column;
    }

    @Override
    public String toString() {
        return label();
    }
}
