package deer.client.driver.postgresql;

import deer.client.db.JdbcMetadata;
import deer.client.db.JdbcMetadata.SchemaKeys;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le chiavi di tutte le tabelle di uno schema da {@code pg_constraint}.
 *
 * <p>Le chiamate di pgJDBC danno le stesse righe, ma passano da
 * {@code information_schema._pg_expandarray} e da una serie di numeri lunga
 * quanto l'indice più largo ammesso: con 5.000 tabelle erano quasi tutto il
 * tempo di lettura del catalogo. Le due query viaggiano insieme.
 *
 * <p>Vale per PostgreSQL vero dalla 9.4, che ha {@code WITH ORDINALITY}: gli
 * altri server che parlano lo stesso protocollo, e i più vecchi, restano alle
 * chiamate del driver. Il server si riconosce prima di provare, perché dentro
 * una transazione una query rifiutata la annullerebbe.
 */
final class PostgresKeys {
    /** Le colonne si chiamano come nei risultati JDBC: vedi {@link JdbcMetadata#keysFromQueries}. */
    private static final String PRIMARY_KEYS = """
            SELECT c.relname AS "TABLE_NAME", a.attname AS "COLUMN_NAME", k.n AS "KEY_SEQ", con.conname AS "PK_NAME"
            FROM pg_catalog.pg_constraint con
            JOIN pg_catalog.pg_class c ON c.oid = con.conrelid
            JOIN pg_catalog.pg_namespace s ON s.oid = c.relnamespace
            CROSS JOIN LATERAL pg_catalog.unnest(con.conkey) WITH ORDINALITY AS k(attnum, n)
            JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = k.attnum
            WHERE con.contype = 'p' AND s.nspname = ?
            ORDER BY c.relname, k.n
            """;
    /** Le regole con i numeri di {@link DatabaseMetaData}, nell'ordine di {@code getImportedKeys}. */
    private static final String FOREIGN_KEYS = """
            SELECT c.relname AS "FKTABLE_NAME", con.conname AS "FK_NAME", k.n AS "KEY_SEQ",
                   rs.nspname AS "PKTABLE_SCHEM", r.relname AS "PKTABLE_NAME",
                   a.attname AS "FKCOLUMN_NAME", ra.attname AS "PKCOLUMN_NAME",
                   %s AS "UPDATE_RULE", %s AS "DELETE_RULE"
            FROM pg_catalog.pg_constraint con
            JOIN pg_catalog.pg_class c ON c.oid = con.conrelid
            JOIN pg_catalog.pg_namespace s ON s.oid = c.relnamespace
            JOIN pg_catalog.pg_class r ON r.oid = con.confrelid
            JOIN pg_catalog.pg_namespace rs ON rs.oid = r.relnamespace
            CROSS JOIN LATERAL ROWS FROM (pg_catalog.unnest(con.conkey), pg_catalog.unnest(con.confkey))
                WITH ORDINALITY AS k(attnum, refnum, n)
            JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = k.attnum
            JOIN pg_catalog.pg_attribute ra ON ra.attrelid = r.oid AND ra.attnum = k.refnum
            WHERE con.contype = 'f' AND s.nspname = ?
            ORDER BY rs.nspname, r.relname, con.conname, k.n
            """.formatted(rule("con.confupdtype"), rule("con.confdeltype"));

    private PostgresKeys() {}

    private static String rule(String column) {
        return "CASE " + column
                + " WHEN 'c' THEN " + DatabaseMetaData.importedKeyCascade
                + " WHEN 'n' THEN " + DatabaseMetaData.importedKeySetNull
                + " WHEN 'd' THEN " + DatabaseMetaData.importedKeySetDefault
                + " WHEN 'r' THEN " + DatabaseMetaData.importedKeyRestrict
                + " ELSE " + DatabaseMetaData.importedKeyNoAction + " END";
    }

    /** Le chiavi dello schema; con le chiamate del driver se il server o la richiesta non sono adatti. */
    static SchemaKeys read(Connection connection, String catalog, String schema) throws SQLException {
        if (schema == null || schema.isEmpty() || !supported(connection)) {
            return JdbcMetadata.keysOfSchema(connection.getMetaData(), catalog, schema);
        }
        try (PreparedStatement ps = connection.prepareStatement(PRIMARY_KEYS + ";" + FOREIGN_KEYS)) {
            ps.setString(1, schema);
            ps.setString(2, schema);
            ps.execute();
            Map<String, String> names = new LinkedHashMap<>();
            Map<String, List<String>> primary = primary(ps, names);
            ps.getMoreResults();
            try (ResultSet rs = ps.getResultSet()) {
                return new SchemaKeys(primary, JdbcMetadata.foreignKeysByTable(rs), names);
            }
        }
    }

    private static Map<String, List<String>> primary(PreparedStatement ps, Map<String, String> names)
            throws SQLException {
        try (ResultSet rs = ps.getResultSet()) {
            return JdbcMetadata.primaryKeysByTable(rs, names);
        }
    }

    private static boolean supported(Connection connection) throws SQLException {
        DatabaseMetaData md = connection.getMetaData();
        int major = md.getDatabaseMajorVersion();
        if (major < 9 || (major == 9 && md.getDatabaseMinorVersion() < 4)) {
            return false;
        }
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT version()")) {
            return rs.next() && PostgresPlugin.isPostgres(rs.getString(1));
        }
    }
}
