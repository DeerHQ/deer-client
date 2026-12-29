package deer.client.sql;

import java.util.Locale;
import java.util.Set;

/**
 * Decide se una riga vuota chiude l'istruzione che c'è prima. La chiude solo
 * se dopo ne comincia un'altra: {@code DELETE FROM ordini}, una riga vuota e
 * {@code WHERE id = 1} sono un'istruzione sola, mentre due {@code SELECT}
 * separate da una riga vuota sono due, anche senza il punto e virgola.
 *
 * <p>Una parola che comincia un'istruzione può anche continuarne una: il
 * {@code SET} di un {@code UPDATE}, la {@code SELECT} di un {@code INSERT} o
 * di una {@code WITH}, l'istruzione dopo {@code EXPLAIN} o dopo l'{@code IF}
 * di SQL Server. Perciò si tiene a mente che cosa aspetta l'istruzione
 * aperta. Nel dubbio non si divide: al più il server segnala un errore,
 * mentre mezza istruzione eseguita da sola può toccare tutte le righe.
 *
 * <p>Una riga che comincia con {@code @} è un comando del client e non SQL:
 * una riga vuota prima o dopo lo stacca sempre.
 */
final class BlankLine {
    private static final Set<String> QUERIES = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE",
            "UPSERT", "WITH", "VALUES", "CREATE", "CALL", "EXECUTE", "DECLARE");

    /** Le parole con cui può cominciare un'istruzione. */
    private static final Set<String> STARTS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE",
            "UPSERT", "WITH", "VALUES", "CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME", "COMMENT", "GRANT", "REVOKE",
            "DENY", "BEGIN", "START", "COMMIT", "ROLLBACK", "SAVEPOINT", "RELEASE", "ABORT", "SET", "RESET", "SHOW",
            "USE", "EXPLAIN", "DESCRIBE", "DESC", "SUMMARIZE", "ANALYZE", "VACUUM", "REINDEX", "OPTIMIZE", "PRAGMA",
            "ATTACH", "DETACH", "CALL", "EXEC", "EXECUTE", "PREPARE", "DEALLOCATE", "DECLARE", "DO", "PRINT",
            "RAISERROR", "THROW", "WAITFOR", "IF", "WHILE", "OPEN", "FETCH", "CLOSE", "LOCK", "UNLOCK", "KILL", "COPY",
            "LOAD", "INSTALL", "EXPORT", "IMPORT", "CHECKPOINT", "FLUSH", "PURGE", "FLASHBACK", "LISTEN", "UNLISTEN",
            "NOTIFY", "DISCARD", "REFRESH", "DBCC", "BACKUP", "RESTORE", "RECONFIGURE", "BULK", "SYSTEM",
            "RETURN", "BREAK", "CONTINUE");

    /** Quelle che restano l'inizio di un'istruzione anche davanti a una parentesi: le altre lì sono funzioni. */
    private static final Set<String> BEFORE_PARENTHESIS = Set.of("SELECT", "VALUES", "EXPLAIN", "COPY", "VACUUM",
            "ANALYZE", "REINDEX", "PRINT", "RAISERROR", "IF", "WHILE", "EXEC", "EXECUTE", "RETURN");

    /** Dopo una sola di queste parole l'istruzione non può essere finita. */
    private static final Set<String> NEVER_ALONE = Set.of("EXPLAIN", "DESCRIBE", "DESC", "SUMMARIZE", "ANALYZE",
            "ALTER", "PREPARE");

    /** Le parole riservate: dopo una virgola o un {@code WHERE} le altre di {@link #STARTS} sono nomi di colonne. */
    private static final Set<String> RESERVED = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH",
            "CREATE", "ALTER", "DROP", "TRUNCATE", "GRANT", "REVOKE", "DENY", "SET", "DECLARE", "EXEC", "EXECUTE",
            "BEGIN", "COMMIT", "ROLLBACK");

    private static final Set<String> BEFORE_A_NAME = Set.of(",", "=", "<", ">", "WHERE", "AND", "OR", "NOT", "BY",
            "FROM", "JOIN", "ON", "SELECT", "HAVING", "USING");

    /** I comandi che l'IF e il WHILE di SQL Server fanno partire. */
    private static final Set<String> GUARDED = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH", "DROP",
            "TRUNCATE", "ALTER", "CREATE", "SET", "EXEC", "EXECUTE", "PRINT", "RAISERROR", "THROW", "DECLARE", "GRANT",
            "REVOKE", "DENY", "COMMIT", "ROLLBACK", "IF", "WHILE", "RETURN", "BREAK", "CONTINUE");

    /** Altre parole con cui un ALTER è completo, ma che non cominciano un'azione dopo una riga vuota. */
    private static final Set<String> ALTER_ENDS = Set.of("RESTART", "INCREMENT", "TRANSFER", "AUTHORIZATION",
            "REGENERATE", "REMOVE", "STATE", "NEXT", "START", "STOP", "MERGE", "REFRESH", "INHERIT", "DEPENDS", "CACHE",
            "NO", "MINVALUE", "MAXVALUE", "CYCLE", "FROM", "IDENTIFIED", "ACCOUNT");

    private static final Set<String> SERVER_OBJECTS = Set.of("TABLE", "VIEW", "INDEX", "PROCEDURE", "PROC", "FUNCTION",
            "TRIGGER", "SCHEMA", "DATABASE", "USER", "LOGIN", "ROLE", "SEQUENCE", "TYPE", "SYNONYM", "STATISTICS");

    private static final Set<String> DATABASE_OPTIONS = Set.of("RECOVERY", "SINGLE_USER", "MULTI_USER",
            "RESTRICTED_USER", "ONLINE", "OFFLINE", "READ_ONLY", "READ_WRITE");

    private static final Set<String> SET_OPERATORS = Set.of("UNION", "EXCEPT", "INTERSECT", "MINUS");

    private static final Set<String> ALTER_ACTIONS = Set.of("ADD", "DROP", "ALTER", "MODIFY", "CHANGE", "RENAME",
            "SET", "RESET", "ENABLE", "DISABLE", "OWNER", "TRUNCATE", "ATTACH", "DETACH", "VALIDATE", "REBUILD",
            "REORGANIZE", "SPLIT", "EXCHANGE", "COMPILE", "AS", "WITH", "UPDATE", "DELETE", "CONVERT", "SWITCH", "MOVE",
            "REPLACE", "COMMENT", "OPTIMIZE", "ANALYZE", "IMPORT", "CHECK", "NOCHECK");

    /** Ciò che segue SET o DROP quando cambiano una colonna di ALTER TABLE. */
    private static final Set<String> COLUMN_CHANGES = Set.of("NOT", "NULL", "DEFAULT", "DATA", "EXPRESSION",
            "IDENTITY", "GENERATED", "STATISTICS", "STORAGE", "COMPRESSION");

    private static final Set<String> CLIENT_COMMANDS = Set.of("SET", "INCLUDE", "EXPORT");
    private static final Set<String> INSERT_SOURCES = Set.of("SELECT", "VALUES", "VALUE", "SET", "DEFAULT", "EXEC",
            "EXECUTE");

    private final SqlFlavor flavor;
    private final SqlLexer lexer;
    private final String script;

    /** La riga in cui si è è un comando del client. */
    private boolean command;
    /** I token dell'istruzione, senza spazi e commenti. */
    private int count;
    private int depth;
    private String verb = "";
    /** L'istruzione non ha ancora la parte che la completa. */
    private boolean waiting;
    /** Fino a qui le altre righe vuote precedono lo stesso token già esaminato. */
    private int nextTokenStart;
    /** L'ultimo token e quello prima, in maiuscolo solo quando servono. */
    private int lastStart;
    private int lastEnd;
    private int beforeStart;
    private int beforeEnd;

    BlankLine(SqlFlavor flavor, SqlLexer lexer, String script) {
        this.flavor = flavor;
        this.lexer = lexer;
        this.script = script;
    }

    /** Un'istruzione è finita: la prossima si legge da capo. */
    void reset() {
        command = false;
        count = 0;
        depth = 0;
        verb = "";
        waiting = false;
        nextTokenStart = 0;
        lastStart = 0;
        lastEnd = 0;
    }

    /** Un token dell'istruzione aperta. Si riusa la parola maiuscola se il divisore l'ha già letta. */
    void token(TokenType type, int start, int end, String upperWord) {
        if (type == TokenType.COMMENT || command) {
            return;
        }
        char c = script.charAt(start);
        if (count == 0 && c == '@') {
            command = true;
            return;
        }
        if (type == TokenType.OPERATOR && c == '(') {
            depth++;
        } else if (type == TokenType.OPERATOR && c == ')') {
            depth = Math.max(0, depth - 1);
        } else if (depth == 0 && (count == 0 || waiting) && word(type) && !named(start)) {
            advance(upperWord != null ? upperWord : upper(start, end), end);
        } else if (depth == 1 && waiting && type == TokenType.KEYWORD && script.charAt(lastStart) == '('
                && Set.of("INSERT", "REPLACE", "UPSERT").contains(verb)
                && Set.of("SELECT", "WITH").contains(upperWord != null ? upperWord : upper(start, end))) {
            // INSERT INTO t (SELECT ...): la query è già qui.
            waiting = false;
        }
        count++;
        beforeStart = lastStart;
        beforeEnd = lastEnd;
        lastStart = start;
        lastEnd = end;
    }

    /** Spazi che non chiudono l'istruzione: un a capo chiude il comando del client, e sotto comincia l'SQL. */
    void space(int start, int end) {
        if (command && script.substring(start, end).indexOf('\n') >= 0) {
            reset();
        }
    }

    private void advance(String word, int end) {
        if (count == 0) {
            begin(word);
            return;
        }
        switch (verb) {
            case "WITH", "EXPLAIN", "FROM" -> {
                if (QUERIES.contains(word)) {
                    begin(word);
                }
            }
            case "IF", "WHILE" -> {
                if (GUARDED.contains(word) && opens(word, end)) {
                    begin(word);
                }
            }
            case "CREATE" -> {
                if (word.equals("WITH") && last().equals("AS")) {
                    begin(word);
                }
            }
            case "INSERT ALL" -> {
                if (word.equals("SELECT") || word.equals("WITH")) {
                    begin(word);
                }
            }
            case "ALTER DEFAULT" -> {
                if (word.equals("GRANT") || word.equals("REVOKE")) {
                    begin(word);
                }
            }
            case "INSERT", "REPLACE", "UPSERT" -> {
                if (word.equals("WITH")) {
                    begin(word);
                } else if (count == 1 && flavor.slashTerminator() && (word.equals("ALL") || word.equals("FIRST"))) {
                    // INSERT ALL di Oracle: ogni INTO ha i suoi VALUES, e la SELECT viene in fondo.
                    verb = "INSERT ALL";
                } else if (word.equals("VALUE") && Set.of("SYSTEM", "USER").contains(last())) {
                    // OVERRIDING SYSTEM VALUE: i valori vengono dopo.
                    return;
                } else if (INSERT_SOURCES.contains(word)) {
                    waiting = false;
                }
            }
            case "UPDATE" -> waiting = !word.equals("SET")
                    && !(flavor.batches() && count == 1 && word.equals("STATISTICS"));
            case "ALTER" -> {
                if (count == 1 && word.equals("DEFAULT")) {
                    verb = "ALTER DEFAULT";
                } else {
                    waiting = !ALTER_ACTIONS.contains(word) && !ALTER_ENDS.contains(word);
                }
            }
            default -> waiting = !Set.of("ON", "TO", "FROM").contains(word);
        }
    }

    private void begin(String word) {
        verb = word;
        waiting = switch (word) {
            case "WITH", "EXPLAIN", "FROM", "INSERT", "REPLACE", "UPSERT", "UPDATE", "ALTER", "CREATE", "GRANT",
                    "REVOKE", "DENY" -> true;
            case "IF", "WHILE" -> flavor.batches();
            default -> false;
        };
    }

    /** Vero se la parola che finisce in {@code end} è un comando, e non una funzione o una colonna confrontata. */
    private boolean opens(String word, int end) {
        String next = text(lexer.cursor(script, end));
        return !next.equals("=") && (!next.equals("(") || BEFORE_PARENTHESIS.contains(word));
    }

    /**
     * Vero se la riga vuota che finisce in {@code after} chiude l'istruzione aperta.
     *
     * @param after la posizione dopo gli spazi
     */
    boolean closes(int after) {
        if (command || count == 0) {
            return true;
        }
        // Fra due righe vuote ci sono solo commenti: la prima non ha chiuso l'istruzione.
        if (after <= nextTokenStart) {
            return false;
        }
        SqlLexer.Cursor t = lexer.cursor(script, after);
        if (!significant(t) || t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR) {
            return true;
        }
        nextTokenStart = t.start();
        if (flavor.batches() && depth == 0 && script.charAt(t.start()) == '(') {
            // Una query tra parentesi: dopo COMMIT o KILL è un'istruzione a sé, altrove può essere una sottoquery.
            return !waiting && !QUERIES.contains(verb) && !Set.of("IF", "WHILE", "SET", "ALTER", "PRINT").contains(verb)
                    && text(t).equals("SELECT");
        }
        boolean at = script.charAt(t.start()) == '@';
        if (!at && (depth > 0 || !word(t.type()))) {
            return false;
        }
        String next = upper(t.start(), t.end());
        if (!at && !STARTS.contains(next)) {
            return false;
        }
        String second = text(t);
        if (at) {
            return CLIENT_COMMANDS.contains(second);
        }
        if (!RESERVED.contains(next) && count > 0 && BEFORE_A_NAME.contains(last())
                && !(last().equals("ON") && (flavor.batches() || verb.equals("SET")))) {
            return false;
        }
        String third = second.isEmpty() ? "" : text(t);
        return starts(next, second, third) && !continues(next, second);
    }

    /** Vero se {@code next}, con ciò che la segue, può essere l'inizio di un'istruzione e non una clausola o un nome. */
    private boolean starts(String next, String second, String third) {
        if (Set.of(",", ".", ")", "=").contains(second)
                || second.equals("(") && !BEFORE_PARENTHESIS.contains(next)) {
            return false;
        }
        return switch (next) {
            case "WITH" -> second.equals("RECURSIVE")
                    || !second.equals("CHECK") && (third.equals("AS") || third.equals("("));
            case "VALUES" -> second.equals("(");
            case "START" -> second.equals("TRANSACTION");
            case "COMMENT" -> second.equals("ON");
            case "REFRESH" -> second.equals("MATERIALIZED");
            case "LOCK" -> !second.equals("IN");
            case "USE" -> !second.equals("INDEX") && !second.equals("KEY");
            case "DO" -> !second.equals("NOTHING") && !second.equals("UPDATE");
            case "IF", "WHILE", "RETURN", "BREAK", "CONTINUE" -> flavor.batches();
            default -> true;
        };
    }

    /** Vero se l'istruzione aperta aspetta proprio {@code next}. */
    private boolean continues(String next, String second) {
        if (count == 1 && NEVER_ALONE.contains(verb)) {
            return true;
        }
        if (waiting && switch (verb) {
            case "INSERT", "REPLACE", "UPSERT" -> Set.of("SELECT", "WITH", "VALUES", "SET", "EXEC", "EXECUTE")
                    .contains(next);
            case "UPDATE" -> next.equals("SET");
            case "ALTER" -> flavor.batches() ? alters(next, second) : ALTER_ACTIONS.contains(next);
            case "CREATE" -> false;
            case "FROM" -> QUERIES.contains(next);
            default -> true;
        }) {
            return true;
        }
        boolean query = verb.equals("SELECT");
        if (switch (verb) {
            case "SELECT", "INSERT", "UPDATE", "DELETE" -> next.equals("DESC") || query && next.equals("FETCH");
            case "ALTER" -> script.charAt(lastStart) == ','
                    || (next.equals("SET") || next.equals("DROP")) && COLUMN_CHANGES.contains(second);
            case "MERGE" -> next.equals("VALUES") || next.equals("DELETE") && second.equals("WHERE");
            case "LOAD" -> next.equals("SET") || next.equals("REPLACE");
            case "CREATE" -> next.equals("DO") && !second.startsWith("$") && !second.startsWith("'")
                    && !second.equals("LANGUAGE")
                    || next.equals("DELETE") && (second.equals("SETTINGS") || second.equals("WHERE"));
            case "DROP" -> count == 2 && next.equals("IF");
            default -> false;
        }) {
            return true;
        }
        return switch (last()) {
            case "UNION", "EXCEPT", "INTERSECT", "MINUS", "DO", "ALSO", "INSTEAD" -> true;
            case "ALL", "DISTINCT" -> SET_OPERATORS.contains(upper(beforeStart, beforeEnd));
            case "AS", "THEN" -> !query;
            case "FOR" -> !query || next.equals("UPDATE");
            case "ELSE" -> flavor.batches();
            // SET NOCOUNT ON è finita: ON aspetta solo le azioni di un vincolo, di una regola o di una tabella temporanea.
            case "ON" -> verb.equals("CREATE") && next.equals("COMMIT")
                    || (verb.equals("CREATE") || verb.equals("ALTER"))
                            && (next.equals("UPDATE") || next.equals("DELETE"))
                            && Set.of("CASCADE", "SET", "NO", "RESTRICT", "TO", "CURRENT_TIMESTAMP", "NOW")
                                    .contains(second);
            case "KEY" -> verb.equals("INSERT") && next.equals("UPDATE");
            case "UPDATE" -> !query && next.equals("SET");
            case "DELETE" -> next.equals("SET") && (second.equals("NULL") || second.equals("DEFAULT"));
            case "COMMIT" -> verb.equals("CREATE") && (next.equals("DELETE") || next.equals("DROP"));
            default -> false;
        };
    }

    /**
     * Vero se in SQL Server {@code next} è l'azione di un ALTER ancora senza. Qui unire due istruzioni le farebbe
     * partire insieme: si continua solo dove la parola dopo lo dice.
     */
    private static boolean alters(String next, String second) {
        return switch (next) {
            case "ALTER", "DROP" -> !SERVER_OBJECTS.contains(second);
            case "SET" -> DATABASE_OPTIONS.contains(second);
            default -> false;
        };
    }

    /** L'ultimo token dell'istruzione in maiuscolo; vuoto se è il nome di una variabile o segue un punto. */
    private String last() {
        return named(lastStart) ? "" : upper(lastStart, lastEnd);
    }

    /** Vero se la parola in {@code start} è una variabile ({@code @open}) o un nome qualificato ({@code t.set}). */
    private boolean named(int start) {
        return start > 0 && (script.charAt(start - 1) == '@' || script.charAt(start - 1) == '.');
    }

    private static boolean word(TokenType type) {
        return type == TokenType.KEYWORD || type == TokenType.IDENTIFIER;
    }

    private String upper(int start, int end) {
        return script.substring(start, end).toUpperCase(Locale.ROOT);
    }

    /** Il prossimo token che non è spazio né commento, in maiuscolo; vuoto se l'istruzione finisce prima. */
    private String text(SqlLexer.Cursor t) {
        return significant(t) && t.type() != TokenType.SEMICOLON && t.type() != TokenType.SLASH_TERMINATOR
                ? upper(t.start(), t.end()) : "";
    }

    private boolean significant(SqlLexer.Cursor t) {
        while (t.next()) {
            // Il commento eseguibile può contenere proprio il WHERE della modifica.
            if (t.type() == TokenType.COMMENT && flavor.equals(SqlFlavor.MYSQL)
                    && (script.startsWith("/*!", t.start()) || script.startsWith("/*M!", t.start()))) {
                return true;
            }
            if (t.type() != TokenType.WHITESPACE && t.type() != TokenType.COMMENT) {
                return true;
            }
        }
        return false;
    }
}
