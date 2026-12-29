package deer.client.sql;

import java.util.Locale;
import java.util.Set;

/** Parole chiave comuni ai dialetti principali, per l'evidenziazione e per gli alias generati. */
public final class SqlKeywords {
    private static final Set<String> KEYWORDS = Set.of(
            "ADD", "ALL", "ALTER", "AND", "ANY", "AS", "ASC", "BEGIN", "BETWEEN", "BODY", "BY", "CASCADE", "CASE",
            "CHECK", "COLUMN", "COMMENT", "COMMIT", "CONSTRAINT", "CREATE", "CROSS", "CURRENT", "CURSOR", "DECLARE",
            "DEFAULT", "DELETE", "DESC", "DISTINCT", "DO", "DROP", "ELSE", "ELSIF", "END", "EXCEPT", "EXCEPTION",
            "EXECUTE", "EXISTS", "EXPLAIN", "FALSE", "FETCH", "FOR", "FOREIGN", "FROM", "FULL", "FUNCTION", "GRANT",
            "GROUP", "HAVING", "IF", "ILIKE", "IN", "INDEX", "INNER", "INSERT", "INTERSECT", "INTO", "IS", "JOIN",
            "KEY", "LANGUAGE", "LEFT", "LIKE", "LIMIT", "LOOP", "MATERIALIZED", "MERGE", "MINUS", "NATURAL", "NOT",
            "NULL", "NULLS", "OFFSET", "ON", "OR", "ORDER", "OUTER", "OVER", "PACKAGE", "PARTITION", "PLAN",
            "PRIMARY", "PROCEDURE", "RAISE", "RECURSIVE", "REFERENCES", "RENAME", "REPLACE", "RETURN", "RETURNING",
            "RETURNS", "REVOKE", "RIGHT", "ROLLBACK", "ROW", "ROWS", "SAVEPOINT", "SCHEMA", "SELECT", "SEQUENCE",
            "SET", "SOME", "TABLE", "THEN", "TO", "TRANSACTION", "TRIGGER", "TRUE", "TRUNCATE", "TYPE", "UNION",
            "UNIQUE", "UPDATE", "USING", "VALUES", "VIEW", "WHEN", "WHERE", "WHILE", "WINDOW", "WITH");

    // Riservate in almeno un dialetto, ma non da evidenziare: valgono solo per gli alias generati.
    // INT1...INT8 perché il numero aggiunto a «int» può formare un'altra parola riservata.
    private static final Set<String> ALIAS_ONLY = Set.of(
            "ANTI", "ARRAY", "ASOF", "AT", "BLOB", "BOTH", "BULK", "CALL", "CAST", "CHAR", "CUBE", "DATE", "DAY",
            "DBCC", "DEC", "DENY", "DISK", "DIV", "DUAL", "DUMP", "EACH", "EXEC", "EXIT", "FILE", "GET", "GLOB",
            "GO", "GOTO", "HOUR", "INT", "INT1", "INT2", "INT3", "INT4", "INT8", "KEYS", "KILL", "LAG", "LEAD",
            "LOAD", "LOCK", "LONG", "MOD", "MODE", "NO", "OF", "OFF", "ONLY", "OPEN", "OUT", "PROC", "RANK",
            "RAW", "READ", "REAL", "RULE", "SAVE", "SEMI", "SHOW", "SIZE", "SQL", "SSL", "TOP", "TRAN", "UID",
            "UNDO", "USE", "USER", "XOR", "YEAR");

    // Senza virgolette non danno un errore: rendono un altro valore, senza dirlo.
    private static final Set<String> VALUES = Set.of(
            "CURRENT_CATALOG", "CURRENT_DATE", "CURRENT_ROLE", "CURRENT_SCHEMA", "CURRENT_TIME",
            "CURRENT_TIMESTAMP", "CURRENT_USER", "LOCALTIME", "LOCALTIMESTAMP", "SESSION_USER", "SYSTEM_USER");
    private static final Set<String> MYSQL_VALUES = Set.of("UTC_DATE", "UTC_TIME", "UTC_TIMESTAMP");
    private static final Set<String> ORACLE_VALUES = Set.of("LEVEL", "ROWID", "ROWNUM", "SYSDATE", "SYSTIMESTAMP",
            "UID", "USER");

    private SqlKeywords() {}

    public static boolean isKeyword(String word) {
        return KEYWORDS.contains(word.toUpperCase(Locale.ROOT));
    }

    /**
     * Vero se la parola, senza virgolette, è un valore del server come {@code CURRENT_DATE} e non il nome di
     * una colonna.
     */
    public static boolean isServerValue(String word, SqlFlavor flavor) {
        String upper = word.toUpperCase(Locale.ROOT);
        return VALUES.contains(upper) || flavor.hashComments() && MYSQL_VALUES.contains(upper)
                || flavor.qQuotes() && ORACLE_VALUES.contains(upper)
                || !flavor.backtickIdentifiers() && upper.equals("USER");
    }

    /** Vero se la parola non si può scrivere senza virgolette come alias di una tabella. */
    public static boolean isReservedAlias(String word) {
        return isKeyword(word) || ALIAS_ONLY.contains(word.toUpperCase(Locale.ROOT));
    }
}
