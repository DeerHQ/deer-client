package deer.client.db;

/**
 * Uno script di amministrazione di sola lettura.
 *
 * @param id il nome breve, uguale per lo stesso controllo su motori diversi: la descrizione è tradotta per id
 * @param version la versione dello script
 * @param permissions i permessi richiesti, come li chiama il motore
 * @param sql la query
 */
public record AdminScript(String id, int version, String permissions, String sql) {}
