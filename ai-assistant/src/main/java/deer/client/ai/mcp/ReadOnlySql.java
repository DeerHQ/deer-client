package deer.client.ai.mcp;

import deer.client.ai.AiProblem;
import deer.client.core.Explanation;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.StatementKind;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Decide se un'istruzione chiesta da un agente esterno è una lettura: una
 * sola istruzione, che comincia con {@code SELECT}, {@code WITH} (senza
 * modifiche) o {@code EXPLAIN} (senza {@code ANALYZE}, che esegue), e che non
 * nomina, fuori da stringhe e identificatori tra virgolette, una parola che
 * scrive o blocca ({@code INTO}, {@code UPDATE}, {@code FOR UPDATE}…). La
 * regola è prudente: rifiuta anche qualche lettura insolita. Si aggiunge alla
 * connessione in sola lettura su cui la query gira.
 */
public final class ReadOnlySql {
    private static final Set<String> FIRST = Set.of("SELECT", "WITH", "EXPLAIN");
    private static final Set<String> FORBIDDEN = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "REPLACE",
            "INTO", "CREATE", "ALTER", "DROP", "TRUNCATE", "RENAME", "GRANT", "REVOKE", "COMMENT", "CALL", "EXEC",
            "EXECUTE", "DO", "COPY", "LOCK", "VACUUM", "ANALYZE", "ANALYSE", "ATTACH", "DETACH", "PRAGMA", "SET",
            "BEGIN", "COMMIT", "ROLLBACK", "SAVEPOINT", "LOAD", "INSTALL", "IMPORT", "EXPORT", "OUTFILE",
            "DUMPFILE", "SHUTDOWN", "KILL", "REFRESH", "CLUSTER", "REINDEX", "DISCARD", "NOTIFY", "LISTEN");

    /**
     * Funzioni che dentro un {@code SELECT} scrivono, leggono file del server,
     * chiudono sessioni o escono verso altri server. Il secondo argine (la
     * transazione in sola lettura) ne ferma solo una parte.
     */
    private static final Set<String> FORBIDDEN_FUNCTIONS = Set.of("PG_TERMINATE_BACKEND", "PG_CANCEL_BACKEND",
            "PG_READ_FILE", "PG_READ_BINARY_FILE", "PG_LS_DIR", "PG_STAT_FILE", "PG_RELOAD_CONF",
            "PG_ROTATE_LOGFILE", "PG_SWITCH_WAL", "PG_CREATE_RESTORE_POINT", "PG_PROMOTE", "PG_LOGICAL_EMIT_MESSAGE",
            "NEXTVAL", "SETVAL", "SET_CONFIG", "LO_IMPORT", "LO_EXPORT", "LO_UNLINK", "LO_CREATE", "LO_PUT",
            "LO_FROM_BYTEA", "XP_CMDSHELL", "OPENQUERY", "OPENROWSET", "OPENDATASOURCE", "LOAD_FILE",
            "LOAD_EXTENSION", "SYS_EXEC", "SYS_EVAL", "WRITEFILE", "READFILE", "EDITFILE", "FSDIR");
    /** Le famiglie di funzioni con effetti, per prefisso: dblink_exec, pg_advisory_lock… */
    private static final List<String> FORBIDDEN_PREFIXES = List.of("DBLINK", "PG_ADVISORY", "PG_TRY_ADVISORY",
            "PG_REPLICATION_", "PG_DROP_", "PG_CREATE_", "LO_");

    private ReadOnlySql() {}

    /**
     * Il motivo per cui l'istruzione non è accettata, o vuoto se è una lettura.
     *
     * @param sql il testo chiesto
     * @param flavor il dialetto della connessione, per dividere e leggere il testo
     */
    public static Optional<Explanation> refusal(String sql, SqlFlavor flavor) {
        SqlFlavor f = flavor == null ? SqlFlavor.STANDARD : flavor;
        if (sql == null || sql.isBlank()) {
            return Optional.of(Explanation.of(AiProblem.SQL_EMPTY));
        }
        // Tre costrutti che il lexer legge diversamente da qualche motore, e che possono nascondere
        // una scrittura: la barra rovesciata nelle stringhe (MySQL, E'…' di PostgreSQL) chiude
        // l'apice per il lexer ma non per il motore; /*! … */ per MySQL è codice, non un commento;
        // --x senza spazio per MySQL è un doppio meno, non un commento. Una lettura non ne ha bisogno.
        if (sql.indexOf('\\') >= 0) {
            return Optional.of(Explanation.of(AiProblem.SQL_BACKSLASH));
        }
        if (sql.contains("/*!")) {
            return Optional.of(Explanation.of(AiProblem.SQL_EXECUTABLE_COMMENT));
        }
        if (java.util.regex.Pattern.compile("--[^\\s-]").matcher(sql).find()) {
            return Optional.of(Explanation.of(AiProblem.SQL_DASH_COMMENT));
        }
        List<SqlStatement> statements = new SqlScriptSplitter(f).split(sql);
        if (statements.size() != 1) {
            return Optional.of(Explanation.of(AiProblem.SQL_MANY_STATEMENTS, statements.size()));
        }
        String text = statements.getFirst().text();
        List<Token> tokens = new SqlLexer(f).tokenize(text).stream().filter(Token::significant).toList();
        if (tokens.isEmpty()) {
            return Optional.of(Explanation.of(AiProblem.SQL_EMPTY));
        }
        String first = word(tokens.getFirst());
        if (!FIRST.contains(first)) {
            return Optional.of(Explanation.of(AiProblem.SQL_ONLY_READS, tokens.getFirst().text()));
        }
        for (int i = 0; i + 1 < tokens.size(); i++) {
            String w = word(tokens.get(i));
            if (!w.isEmpty() && tokens.get(i + 1).text().equals("(")
                    && (FORBIDDEN_FUNCTIONS.contains(w) || FORBIDDEN_PREFIXES.stream().anyMatch(w::startsWith))) {
                return Optional.of(Explanation.of(AiProblem.SQL_FUNCTION, tokens.get(i).text()));
            }
        }
        for (Token t : tokens) {
            String w = word(t);
            if (FORBIDDEN.contains(w)) {
                return Optional.of(Explanation.of(AiProblem.SQL_WORD, t.text()));
            }
            if (t.type() == TokenType.SEMICOLON && t != tokens.getLast()) {
                return Optional.of(Explanation.of(AiProblem.SQL_ONE_STATEMENT));
            }
        }
        if (!first.equals("EXPLAIN") && SqlClassifier.classify(text, f) != StatementKind.QUERY) {
            return Optional.of(Explanation.of(AiProblem.SQL_NOT_A_READ));
        }
        return Optional.empty();
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }
}
