package deer.client.db;

import deer.client.sql.SingleTableSelect;

/**
 * La tabella che una lettura ha letto, stabilita sulla sessione che l'ha
 * eseguita e nel momento in cui l'ha eseguita: dopo, lo schema della sessione
 * può essere un altro. Solo con questa un risultato si modifica.
 *
 * @param catalog il catalogo, o {@code null} se il motore non lo usa
 * @param schema lo schema, o {@code null} se il motore non lo usa
 * @param schemaQuoted vero se lo schema è già il nome del database, o era scritto tra virgolette
 * @param table il nome della tabella
 * @param tableQuoted vero se il nome è già quello del database, o era scritto tra virgolette
 */
public record TableOrigin(String catalog, String schema, boolean schemaQuoted, String table, boolean tableQuoted) {

    /** Catalogo e schema dati, con la tabella com'è scritta nella lettura. */
    public static TableOrigin of(String catalog, String schema, boolean schemaQuoted, SingleTableSelect source) {
        return new TableOrigin(catalog, schema, schemaQuoted, source.table(), source.tableQuoted());
    }
}
