package deer.client.sqltools;

/**
 * Una colonna di una tabella o di una vista.
 *
 * @param name il nome, così come lo restituisce il database
 * @param type il tipo, per esempio {@code integer}; può essere vuoto
 */
public record ColumnRef(String name, String type) {
}
