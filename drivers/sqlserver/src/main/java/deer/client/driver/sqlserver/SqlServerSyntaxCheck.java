package deer.client.driver.sqlserver;

import deer.client.db.SyntaxProblem;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sql.TsqlChecker;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Il controllo di sola sintassi con {@code SET PARSEONLY ON}. */
final class SqlServerSyntaxCheck {
    /** Con PARSEONLY anche uno {@code SET ... OFF} vale mentre il server legge: lo script non deve averne. */
    private static final Set<String> SWITCHES = Set.of("PARSEONLY", "NOEXEC", "FMTONLY");
    private static final int TIMEOUT_SECONDS = 30;

    private SqlServerSyntaxCheck() {}

    static Optional<String> blocker(String script) {
        for (Token t : new SqlLexer(SqlFlavor.SQLSERVER).tokenize(script)) {
            if (t.type() != TokenType.COMMENT && t.type() != TokenType.STRING) {
                String word = t.text().toUpperCase(Locale.ROOT);
                if (SWITCHES.contains(word)) {
                    return Optional.of(word);
                }
            }
        }
        return Optional.empty();
    }

    static List<SyntaxProblem> run(Connection connection, String script) throws SQLException {
        if (blocker(script).isPresent()) {
            throw new SQLException("PARSEONLY");
        }
        List<SyntaxProblem> found = new ArrayList<>();
        try (Statement st = connection.createStatement()) {
            st.setEscapeProcessing(false);
            st.setQueryTimeout(TIMEOUT_SECONDS);
            st.execute("SET PARSEONLY ON");
            for (TsqlChecker.Batch batch : TsqlChecker.batches(TsqlChecker.mask(script))) {
                try {
                    st.execute(batch.text());
                } catch (SQLException e) {
                    String state = e.getSQLState();
                    if (state != null && (state.startsWith("08") || state.equals("HY008"))) {
                        throw e;
                    }
                    for (SQLException each = e; each != null; each = each.getNextException()) {
                        found.add(new SyntaxProblem(batch.line() + line(each) - 1, each.getMessage()));
                    }
                }
            }
        }
        return found;
    }

    /** La riga nel lotto. Il driver si carica a parte, quindi la si chiede per riflessione. */
    private static int line(SQLException e) {
        try {
            Object error = e.getClass().getMethod("getSQLServerError").invoke(e);
            if (error != null) {
                Object line = error.getClass().getMethod("getLineNumber").invoke(error);
                return Math.max(1, ((Number) line).intValue());
            }
        } catch (ReflectiveOperationException ignored) {
            // Non è un errore del server: la prima riga del lotto.
        }
        return 1;
    }
}
