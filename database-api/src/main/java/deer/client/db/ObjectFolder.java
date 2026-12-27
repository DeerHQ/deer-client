package deer.client.db;

import deer.client.core.Explanation;

/**
 * Una cartella di oggetti che {@link java.sql.DatabaseMetaData} non descrive,
 * letta con una query del dialetto. La query riceve lo schema come unico
 * parametro e restituisce il nome nella prima colonna e un dettaglio
 * facoltativo nella seconda.
 *
 * @param kind tipo degli oggetti
 * @param label nome della cartella
 * @param sql query parametrizzata
 */
public record ObjectFolder(MetaKind kind, Explanation label, String sql) {}
