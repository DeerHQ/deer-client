package deer.client.sql;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Dice se un'istruzione scriverebbe nel database, per l'interruttore «Solo
 * lettura». Parte da {@link SqlClassifier}: scrive tutto ciò che
 * {@link StatementKind#modifies()} (DML, DDL, distruttive e il resto che non
 * si riconosce, come i blocchi procedurali), e in più due letture solo
 * apparenti: {@code EXPLAIN ANALYZE} di un'istruzione che modifica, che la
 * esegue davvero, e {@code SELECT ... INTO}, che crea una tabella o scrive
 * un file. Le istruzioni di transazione non scrivono da sole.
 *
 * <p>Una funzione con effetti chiamata da una {@code SELECT} non si vede dal
 * testo: lì resta la connessione in sola lettura del profilo.
 */
public final class SqlWrites {
    private static final Set<String> EXECUTED_BY_ANALYZE = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT",
            "REPLACE", "CREATE", "DROP", "ALTER", "TRUNCATE", "CALL", "EXECUTE", "REFRESH", "COPY");

    /** Parole riservate che cominciano un'istruzione: in una lettura non possono comparire fuori dagli apici. */
    private static final Set<String> STARTS_IN_BATCH = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "TRUNCATE",
            "CREATE", "ALTER", "DROP", "EXEC", "EXECUTE", "GRANT", "REVOKE", "DENY", "COMMIT", "ROLLBACK", "SAVE",
            "BEGIN", "DECLARE", "SET", "IF", "WHILE", "GOTO", "WAITFOR", "PRINT", "RAISERROR", "USE", "KILL",
            "SHUTDOWN", "BACKUP", "RESTORE", "DBCC", "RECONFIGURE", "CHECKPOINT", "BULK", "WRITETEXT", "UPDATETEXT");

    private SqlWrites() {}

    /**
     * Vero se, dove il server esegue un lotto intero, una seconda istruzione segue la prima: lì non serve un punto e
     * virgola per separarle. Altrove è sempre falso.
     */
    public static boolean startsAnother(String statement, SqlFlavor flavor) {
        return flavor.batches() && SqlClassifier.lexer(flavor).tokenize(statement).stream()
                .filter(Token::significant).map(SqlWrites::word).anyMatch(STARTS_IN_BATCH::contains);
    }

    /** Come {@link #writes(String, SqlFlavor)}, quando il dialetto non si sa. */
    public static boolean writes(String statement) {
        return writes(statement, SqlFlavor.POSTGRESQL);
    }

    /** Vero se l'istruzione, scritta in quel dialetto, scriverebbe nel database. */
    public static boolean writes(String statement, SqlFlavor flavor) {
        if (statement == null || statement.isBlank()) {
            return false;
        }
        StatementKind kind = SqlClassifier.classify(statement, flavor);
        if (kind == StatementKind.TRANSACTION) {
            return false;
        }
        if (kind.modifies()) {
            return true;
        }
        List<Token> tokens = SqlClassifier.lexer(flavor).tokenize(statement).stream().filter(Token::significant).toList();
        if (tokens.isEmpty()) {
            return false;
        }
        String first = word(tokens.getFirst());
        if (first.equals("EXPLAIN")) {
            boolean analyze = tokens.stream().map(SqlWrites::word)
                    .anyMatch(w -> w.equals("ANALYZE") || w.equals("ANALYSE"));
            return analyze && tokens.stream().map(SqlWrites::word).anyMatch(EXECUTED_BY_ANALYZE::contains);
        }
        if (first.equals("SELECT") || first.equals("WITH")) {
            int depth = 0;
            for (Token t : tokens) {
                if (t.text().equals("(")) {
                    depth++;
                } else if (t.text().equals(")")) {
                    depth = Math.max(0, depth - 1);
                } else if (depth == 0 && word(t).equals("INTO")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }
}
