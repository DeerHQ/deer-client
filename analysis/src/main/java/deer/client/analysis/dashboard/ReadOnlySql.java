package deer.client.analysis.dashboard;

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

/**
 * Il controllo delle query delle dashboard: una sola istruzione, di sola
 * lettura per {@link SqlClassifier}, senza {@code SELECT ... INTO} né
 * {@code FOR UPDATE}. Una dashboard si aggiorna da sola: non deve mai poter
 * scrivere.
 */
public final class ReadOnlySql {
    private ReadOnlySql() {}

    /** Perché una query non va bene. */
    public enum Reason {
        /** Non c'è nessuna query. */
        EMPTY,
        /** Non è una sola istruzione. */
        SEVERAL_STATEMENTS,
        /** L'istruzione non è una lettura. */
        NOT_A_READ,
        /** {@code SELECT ... INTO} crea o scrive dati. */
        SELECT_INTO,
        /** {@code FOR UPDATE} o {@code FOR SHARE} bloccano le righe. */
        LOCKS_ROWS
    }

    /**
     * Il motivo di un rifiuto, come dati: l'applicazione lo dice nella lingua dell'interfaccia.
     *
     * @param reason perché
     * @param detail quante istruzioni, il genere dell'istruzione o la parola dopo {@code FOR}; vuoto negli altri casi
     */
    public record Problem(Reason reason, String detail) {
        /** Il motivo in italiano, per chi non traduce. */
        public String message() {
            return switch (reason) {
                case EMPTY -> "La query è vuota";
                case SEVERAL_STATEMENTS -> "Una tessera esegue una sola istruzione, non " + detail;
                case NOT_A_READ -> "Una dashboard esegue solo letture: l'istruzione è " + detail;
                case SELECT_INTO -> "Una dashboard esegue solo letture: SELECT ... INTO crea o scrive dati";
                case LOCKS_ROWS -> "Una dashboard esegue solo letture: FOR " + detail + " blocca le righe";
            };
        }
    }

    /** Una query rifiutata da {@link #require}. */
    public static final class RefusedException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        private final transient Problem problem;

        RefusedException(Problem problem) {
            super(problem.message());
            this.problem = problem;
        }

        /** Il motivo. */
        public Problem problem() {
            return problem;
        }
    }

    /**
     * Il motivo per cui la query non va bene.
     *
     * @return vuoto se è una lettura singola
     */
    public static Optional<Problem> problem(String sql, SqlFlavor flavor) {
        if (sql == null || sql.isBlank()) {
            return refused(Reason.EMPTY, "");
        }
        List<SqlStatement> statements = new SqlScriptSplitter(flavor).split(sql).stream()
                .filter(s -> !s.text().isBlank()).toList();
        if (statements.size() != 1) {
            return refused(Reason.SEVERAL_STATEMENTS, String.valueOf(statements.size()));
        }
        String text = statements.getFirst().text();
        List<String> words = new SqlLexer(flavor).tokenize(text).stream().filter(Token::significant)
                .filter(t -> t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER)
                .map(t -> t.text().toUpperCase(Locale.ROOT)).toList();
        StatementKind kind = SqlClassifier.classify(text, flavor);
        if (kind != StatementKind.QUERY && !(words.contains("INTO") && words.getFirst().equals("SELECT"))) {
            return refused(Reason.NOT_A_READ, kind.name());
        }
        if (words.contains("INTO")) {
            return refused(Reason.SELECT_INTO, "");
        }
        for (int i = 0; i + 1 < words.size(); i++) {
            if (words.get(i).equals("FOR") && (words.get(i + 1).equals("UPDATE") || words.get(i + 1).equals("SHARE"))) {
                return refused(Reason.LOCKS_ROWS, words.get(i + 1));
            }
        }
        return Optional.empty();
    }

    private static Optional<Problem> refused(Reason reason, String detail) {
        return Optional.of(new Problem(reason, detail));
    }

    /**
     * Controlla la query.
     *
     * @throws RefusedException con il motivo, se non è una lettura singola
     */
    public static String require(String sql, SqlFlavor flavor) {
        problem(sql, flavor).ifPresent(p -> {
            throw new RefusedException(p);
        });
        return sql.strip();
    }
}
