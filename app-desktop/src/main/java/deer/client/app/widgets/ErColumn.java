package deer.client.app.widgets;

import java.util.Objects;

/**
 * Una colonna di una tabella del diagramma ER.
 *
 * @param name nome della colonna
 * @param type tipo, mostrato in grigio; anche null
 * @param primaryKey fa parte della chiave primaria
 * @param foreignKey fa parte di una chiave esterna
 * @param nullable ammette NULL
 */
public record ErColumn(String name, String type, boolean primaryKey, boolean foreignKey, boolean nullable) {
    /** Controlla il nome; il tipo mancante diventa vuoto. */
    public ErColumn {
        Objects.requireNonNull(name, "name");
        type = type == null ? "" : type;
    }
}
