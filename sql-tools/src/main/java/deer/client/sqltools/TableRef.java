package deer.client.sqltools;

/**
 * Una tabella o una vista del catalogo.
 *
 * @param schema lo schema, o {@code null} se il database non ne ha
 * @param name il nome, così come lo restituisce il database
 * @param kind tabella o vista
 */
public record TableRef(String schema, String name, Kind kind) {
    /** Il tipo di oggetto. */
    public enum Kind {
        /** Una tabella. */
        TABLE,
        /** Una vista. */
        VIEW
    }
}
