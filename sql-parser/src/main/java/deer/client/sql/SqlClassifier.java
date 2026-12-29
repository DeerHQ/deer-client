package deer.client.sql;

import deer.client.sql.grammar.PostgresqlParser;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.antlr.v4.runtime.tree.ParseTree;

/**
 * Classifica un'istruzione per le conferme, la sola lettura e le transazioni.
 *
 * <p>Il tipo viene dalle prime parole, ma un testo può contenere più di
 * quanto dica il suo inizio: un driver esegue tutto ciò che riceve, anche dove
 * lo splitter vede un'istruzione sola (SQL Server va a capo senza {@code ;},
 * un {@code AS begin} fa credere a un blocco procedurale). Per questo ogni
 * istruzione nascosta al livello zero delle parentesi, e ogni modifica dentro
 * un {@code WITH}, conta con la sua gravità, e vince la più grave.
 */
public final class SqlClassifier {
    /** Le parole con cui comincia un'istruzione che modifica. */
    private static final Set<String> STARTERS = Set.of("DROP", "TRUNCATE", "DELETE", "UPDATE", "INSERT", "MERGE",
            "ALTER", "CREATE", "GRANT", "REVOKE", "EXEC", "EXECUTE", "CALL", "COPY", "RENAME", "REPLACE", "UPSERT");
    /**
     * Dopo queste parole un {@code STARTER} fa parte dell'istruzione: {@code ON DELETE},
     * {@code FOR UPDATE}, {@code THEN INSERT}, {@code DO UPDATE}, {@code KEY UPDATE},
     * {@code OR REPLACE}, {@code BEFORE INSERT OR UPDATE OF}…
     */
    private static final Set<String> CONTINUES = Set.of("ON", "FOR", "THEN", "DO", "KEY", "OR", "BEFORE", "AFTER",
            "OF", "INSTEAD", "GRANT", "REVOKE", "EACH", "TO", "WITH", "EXPLAIN");
    /** Le istruzioni che possono restituire le righe che modificano. */
    private static final Set<String> CHANGES_ROWS = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE", "UPSERT");
    /** I corpi di routine e trigger contengono istruzioni che non girano alla creazione. */
    private static final Set<String> ROUTINES = Set.of("PROCEDURE", "FUNCTION", "TRIGGER", "PACKAGE", "EVENT",
            "RULE", "BODY", "PROC");
    /** Gli oggetti senza corpo: chi li crea non nasconde istruzioni. */
    private static final Set<String> PLAIN_OBJECTS = Set.of("TABLE", "INDEX", "VIEW", "SCHEMA", "SEQUENCE", "USER",
            "ROLE", "DATABASE", "DOMAIN", "EXTENSION", "TYPE", "MATERIALIZED");
    /** Le PRAGMA di SQLite che con un argomento tra parentesi leggono soltanto. */
    private static final Set<String> READ_PRAGMAS = Set.of("TABLE_INFO", "TABLE_XINFO", "TABLE_LIST", "INDEX_LIST",
            "INDEX_INFO", "INDEX_XINFO", "FOREIGN_KEY_LIST", "FOREIGN_KEY_CHECK", "INTEGRITY_CHECK", "QUICK_CHECK");
    /** I commenti eseguibili di MySQL: {@code /*!50000 … *}{@code /} per MySQL è codice. */
    private static final Pattern MYSQL_CODE = Pattern.compile("/\\*!\\d*(.*?)\\*/", Pattern.DOTALL);

    /** Le parole con cui comincia, in un lotto di SQL Server, un'istruzione che legge soltanto. */
    private static final Set<String> BATCH_READS = Set.of("DECLARE", "SET", "SELECT", "WITH");
    /**
     * Le parole che in un lotto di SQL Server fanno altro che leggere, ovunque stiano: il {@code ;} non
     * è obbligatorio, e un'istruzione può cominciare dopo qualunque altra.
     */
    private static final Set<String> BATCH_UNKNOWN = Set.of("BEGIN", "COMMIT", "ROLLBACK", "SAVE", "IF", "WHILE", "RETURN",
            "GOTO", "WAITFOR", "THROW", "RAISERROR", "OPEN", "FETCH", "CLOSE", "DEALLOCATE", "DBCC", "BACKUP",
            "RESTORE", "KILL", "SHUTDOWN", "DENY", "RECONFIGURE", "BULK", "ENABLE", "DISABLE", "USE", "CHECKPOINT",
            "WRITETEXT", "UPDATETEXT", "REVERT", "SEND", "RECEIVE", "OPENROWSET", "OPENQUERY", "NEXT");

    private SqlClassifier() {}

    /** Come {@link #classify(String, SqlFlavor)}, quando il dialetto non si sa. */
    public static StatementKind classify(String statement) {
        return classify(statement, SqlFlavor.POSTGRESQL);
    }

    /**
     * Le parole da guardare. Contano i commenti e le stringhe di chi eseguirà: in MySQL
     * {@code DELETE FROM t # WHERE id = 1} cancella tutto. Dove {@code #} e la barra inversa non sono
     * speciali, e senza le parentesi quadre di SQL Server, si legge come PostgreSQL, che conosce più forme di stringa.
     */
    static SqlLexer lexer(SqlFlavor flavor) {
        return new SqlLexer(flavor.hashComments() || flavor.backslashEscapes()
                || flavor.bracketIdentifiers() ? flavor : SqlFlavor.POSTGRESQL);
    }

    /** Il tipo di un'istruzione scritta in un dialetto. */
    public static StatementKind classify(String statement, SqlFlavor flavor) {
        String text = statement.contains("/*!") ? MYSQL_CODE.matcher(statement).replaceAll(" $1 ") : statement;
        List<Token> tokens = lexer(flavor).tokenize(text).stream().filter(Token::significant).toList();
        if (tokens.isEmpty()) {
            return StatementKind.OTHER;
        }
        if (SqlBatches.needsBatch(text, flavor)) {
            return batch(tokens);
        }
        if (flavor.equals(SqlFlavor.POSTGRESQL) && text(tokens, 0).equals("(")) {
            return parenthesizedRead(statement) ? StatementKind.QUERY : StatementKind.OTHER;
        }
        StatementKind kind = segment(tokens, 0);
        String first = word(tokens, 0);
        boolean routine = (first.equals("CREATE") || first.equals("ALTER")) && routine(tokens);
        if (kind == StatementKind.OTHER || routine) {
            return kind;
        }
        int depth = 0;
        for (int i = 1; i < tokens.size(); i++) {
            String t = tokens.get(i).text();
            if (t.equals("(")) {
                depth++;
                continue;
            }
            if (t.equals(")")) {
                depth = Math.max(0, depth - 1);
                continue;
            }
            // Al livello zero ogni istruzione nascosta; dentro le parentesi solo le modifiche nei WITH.
            boolean nested = depth > 0 && first.equals("WITH");
            if ((depth == 0 || nested) && starts(tokens, i)) {
                kind = worse(kind, nested ? StatementKind.DML : StatementKind.QUERY);
                kind = worse(kind, segment(tokens, i));
            }
        }
        if (kind == StatementKind.QUERY && (first.equals("SELECT") || first.equals("WITH"))
                && hasAtDepthZero(tokens, 0, "INTO")) {
            // SELECT … INTO crea una tabella (PostgreSQL, SQL Server) o scrive un file (MySQL).
            return StatementKind.DML;
        }
        return kind;
    }

    /** La grammatica riconosce le query tra parentesi, anche con operatori insiemistici. */
    private static boolean parenthesizedRead(String statement) {
        var analyzer = (AntlrSqlAnalyzer) SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL);
        var errors = new ArrayList<SqlSyntaxError>();
        PostgresqlParser.ScriptContext script;
        try {
            script = (PostgresqlParser.ScriptContext) new GrammarFacts(analyzer).parse(statement, 0, errors);
        } catch (StackOverflowError e) {
            // Una query troppo annidata per la grammatica resta di tipo sconosciuto.
            return false;
        }
        if (!errors.isEmpty() || script.statement().size() != 1 || script.statement(0).queryStatement() == null) {
            return false;
        }
        ArrayDeque<ParseTree> parts = new ArrayDeque<>();
        parts.push(script.statement(0).queryStatement());
        while (!parts.isEmpty()) {
            ParseTree part = parts.pop();
            if (part instanceof PostgresqlParser.IntoClauseContext
                    || part instanceof PostgresqlParser.CteBodyContext cte && cte.query() == null) {
                return false;
            }
            for (int i = 0; i < part.getChildCount(); i++) {
                parts.push(part.getChild(i));
            }
        }
        return true;
    }

    /**
     * Il tipo di un lotto di SQL Server, che comincia di solito con {@code DECLARE}: la più grave delle
     * sue istruzioni. È una lettura solo se dichiara, assegna variabili e legge; con una parola che non
     * si sa giudicare resta {@link StatementKind#OTHER}, che chiede conferma.
     */
    private static StatementKind batch(List<Token> tokens) {
        StatementKind kind = StatementKind.QUERY;
        boolean begins = true;
        int depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                depth = Math.max(0, depth - 1);
            }
            String word = word(tokens, i);
            if (starts(tokens, i)) {
                kind = worse(kind, segment(tokens, i));
            } else if (BATCH_UNKNOWN.contains(word)) {
                kind = worse(kind, StatementKind.OTHER);
            } else if (word.equals("INTO") && depth == 0) {
                kind = worse(kind, StatementKind.DML);
            } else if (word.equals("SET") && !text(tokens, i + 1).equals("@") && kind == StatementKind.QUERY) {
                // Un'opzione della sessione; dentro un UPDATE il tipo è già più grave.
                kind = StatementKind.OTHER;
            } else if (begins && !BATCH_READS.contains(word) && t.type() != TokenType.SEMICOLON) {
                kind = worse(kind, StatementKind.OTHER);
            }
            begins = depth == 0 && t.type() == TokenType.SEMICOLON;
        }
        return kind;
    }

    private static String text(List<Token> tokens, int i) {
        return i < tokens.size() ? tokens.get(i).text() : "";
    }

    /**
     * Vero se le righe che l'istruzione restituisce sono quelle che ha modificato, una per una:
     * {@code INSERT}, {@code UPDATE}, {@code DELETE} o {@code MERGE} con {@code RETURNING}, o con
     * {@code OUTPUT} di SQL Server. Non lo sono quelle di una {@code SELECT} che legge da una
     * modifica dentro un {@code WITH}.
     */
    public static boolean returnsChangedRows(String statement, SqlFlavor flavor) {
        List<Token> tokens = lexer(flavor).tokenize(statement).stream().filter(Token::significant).toList();
        int depth = 0;
        boolean changes = false;
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i).text();
            if (t.equals("(")) {
                depth++;
            } else if (t.equals(")")) {
                depth = Math.max(0, depth - 1);
            } else if (depth == 0 && !changes) {
                String w = word(tokens, i);
                if (w.equals("SELECT") || w.equals("VALUES") || w.equals("EXPLAIN")) {
                    return false;
                }
                changes = CHANGES_ROWS.contains(w);
            } else if (depth == 0 && (word(tokens, i).equals("RETURNING") || word(tokens, i).equals("OUTPUT"))) {
                return true;
            }
        }
        return false;
    }

    /** Il tipo dell'istruzione che comincia in {@code from}, fino alla sua fine. */
    private static StatementKind segment(List<Token> tokens, int from) {
        int end = end(tokens, from);
        String first = word(tokens, from);
        return switch (first) {
            case "SELECT", "SHOW", "EXPLAIN", "VALUES", "DESCRIBE", "DESC", "TABLE" -> StatementKind.QUERY;
            case "PRAGMA" -> pragma(tokens, from, end);
            case "WITH" -> StatementKind.QUERY;
            case "INSERT", "MERGE", "UPSERT", "REPLACE", "COPY", "CALL" -> StatementKind.DML;
            case "UPDATE", "DELETE" -> filtered(tokens, from, end)
                    ? StatementKind.DML : StatementKind.DESTRUCTIVE;
            case "DROP", "TRUNCATE" -> StatementKind.DESTRUCTIVE;
            case "ALTER" -> hasAny(tokens.subList(from, end), Set.of("DROP")) ? StatementKind.DESTRUCTIVE
                    : StatementKind.DDL;
            case "CREATE", "COMMENT", "GRANT", "REVOKE", "RENAME" -> StatementKind.DDL;
            case "COMMIT", "ROLLBACK", "SAVEPOINT", "RELEASE", "START", "END" -> StatementKind.TRANSACTION;
            case "BEGIN" -> end - from <= 2 ? StatementKind.TRANSACTION : StatementKind.OTHER;
            default -> StatementKind.OTHER;
        };
    }

    /** Dove finisce l'istruzione che comincia in {@code from}: a un {@code ;}, a una parentesi che chiude o alla prossima. */
    private static int end(List<Token> tokens, int from) {
        int depth = 0;
        for (int i = from + 1; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                if (--depth < 0) {
                    return i;
                }
            } else if (depth == 0 && (t.type() == TokenType.SEMICOLON || starts(tokens, i))) {
                return i;
            }
        }
        return tokens.size();
    }

    /** Vero se in {@code i} comincia un'istruzione che modifica, e non è un pezzo di quella intorno. */
    private static boolean starts(List<Token> tokens, int i) {
        if (!STARTERS.contains(word(tokens, i))) {
            return false;
        }
        if (i + 1 < tokens.size() && tokens.get(i + 1).text().equals("(")) {
            return false; // una funzione: replace(…), insert(…) di MySQL
        }
        if (i == 0) {
            return true;
        }
        Token before = tokens.get(i - 1);
        if (before.text().equals(",") || before.text().equals(".")) {
            return false; // GRANT SELECT, INSERT …; schema.update
        }
        return !CONTINUES.contains(word(tokens, i - 1));
    }

    /** Vero se {@code CREATE} o {@code ALTER} riguarda una routine, un trigger o un package, che hanno un corpo. */
    private static boolean routine(List<Token> tokens) {
        for (int i = 1; i < Math.min(tokens.size(), 10); i++) {
            String w = word(tokens, i);
            if (PLAIN_OBJECTS.contains(w)) {
                return false;
            }
            if (ROUTINES.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static StatementKind pragma(List<Token> tokens, int from, int end) {
        String name = "";
        for (int i = from + 1; i < end; i++) {
            String t = tokens.get(i).text();
            if (t.equals("=")) {
                return StatementKind.OTHER;
            }
            if (t.equals("(")) {
                return READ_PRAGMAS.contains(name) ? StatementKind.QUERY : StatementKind.OTHER;
            }
            if (!t.equals(".")) {
                name = t.toUpperCase(Locale.ROOT);
            }
        }
        return StatementKind.QUERY;
    }

    private static StatementKind worse(StatementKind a, StatementKind b) {
        return rank(b) > rank(a) ? b : a;
    }

    private static int rank(StatementKind k) {
        return switch (k) {
            case QUERY -> 0;
            case TRANSACTION -> 1;
            case DML -> 2;
            case OTHER -> 3;
            case DDL -> 4;
            case DESTRUCTIVE -> 5;
        };
    }

    /** Vero se la modifica ha una {@code WHERE} sua, non di una {@code SELECT} che segue senza {@code ;}. */
    private static boolean filtered(List<Token> tokens, int from, int end) {
        int depth = 0;
        for (int i = from; i < end; i++) {
            String t = tokens.get(i).text();
            if (t.equals("(")) {
                depth++;
            } else if (t.equals(")")) {
                depth--;
            } else if (depth == 0 && word(tokens, i).equals("WHERE")) {
                return true;
            } else if (depth == 0 && word(tokens, i).equals("SELECT")) {
                return false;
            }
        }
        return false;
    }

    private static boolean hasAtDepthZero(List<Token> tokens, int from, String word) {
        int depth = 0;
        for (int i = from; i < tokens.size(); i++) {
            String t = tokens.get(i).text();
            if (t.equals("(")) {
                depth++;
            } else if (t.equals(")")) {
                depth--;
            } else if (depth == 0 && word(tokens, i).equals(word)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAny(List<Token> tokens, Set<String> words) {
        for (int i = 0; i < tokens.size(); i++) {
            if (words.contains(word(tokens, i))) {
                return true;
            }
        }
        return false;
    }

    private static String word(List<Token> tokens, int i) {
        Token t = tokens.get(i);
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT)
                : "";
    }
}
