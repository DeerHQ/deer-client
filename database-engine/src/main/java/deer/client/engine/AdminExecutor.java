package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.admin.AdminStatement;
import deer.client.sql.StatementKind;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Esegue le istruzioni dell'amministrazione (utenti, privilegi,
 * manutenzione, partizioni) su una connessione sua, aperta per l'occasione
 * e chiusa alla fine, sempre in auto-commit: {@code VACUUM} e simili non
 * girano dentro una transazione, e le transazioni dell'editor non si
 * mescolano con queste.
 *
 * <p>Le guardie sono quelle di {@link DatabaseSession#execute}: su una
 * connessione in sola lettura si rifiuta, in un ambiente protetto serve la
 * conferma. Le istruzioni si eseguono una alla volta e ci si ferma al primo
 * errore. L'output (avvisi del server, righe restituite, righe toccate) va a
 * chi lo chiede riga per riga. Il testo eseguito non compare mai nell'output,
 * nei log o negli errori: lì c'è solo {@link AdminStatement#shown()}, e i
 * frammenti segreti si tolgono anche dai messaggi del database.
 */
public final class AdminExecutor {
    /** Righe massime di un risultato copiate nell'output. */
    static final int MAX_OUTPUT_ROWS = 500;

    private final ConnectionProfile profile;
    private final ConnectionFactory.Opener opener;
    private final Runnable executed;
    private final AtomicReference<Statement> running = new AtomicReference<>();
    private volatile boolean cancelled;

    AdminExecutor(ConnectionProfile profile, ConnectionFactory.Opener opener) {
        this(profile, opener, () -> {});
    }

    /**
     * @param executed chiamato dopo ogni corsa che ha eseguito almeno
     *     un'istruzione, anche se poi si è fermata a un errore: utenti, ruoli e
     *     partizioni compaiono nel navigator, e ciò che è stato letto prima è vecchio
     */
    AdminExecutor(ConnectionProfile profile, ConnectionFactory.Opener opener, Runnable executed) {
        this.profile = Objects.requireNonNull(profile, "profile");
        this.opener = Objects.requireNonNull(opener, "opener");
        this.executed = Objects.requireNonNull(executed, "executed");
    }

    /**
     * Esegue le istruzioni in un thread suo.
     *
     * @param statements le istruzioni, nell'ordine
     * @param confirmed vero se l'utente ha già confermato (ambienti protetti)
     * @param output chi riceve l'output, una riga alla volta, da un thread qualunque
     * @return quante istruzioni sono andate a buon fine; fallisce con
     *     {@link DatabaseException} al primo errore, con il numero dell'istruzione
     */
    public CompletableFuture<Integer> run(List<AdminStatement> statements, boolean confirmed,
            Consumer<String> output) {
        List<AdminStatement> list = List.copyOf(statements);
        try {
            guard(confirmed);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        cancelled = false;
        Consumer<String> out = output == null ? line -> {} : output;
        CompletableFuture<Integer> result = new CompletableFuture<>();
        Thread.ofVirtual().name("admin-" + profile.name()).start(() -> {
            try {
                result.complete(runNow(list, out));
            } catch (DatabaseException e) {
                result.completeExceptionally(e);
            } catch (RuntimeException e) {
                result.completeExceptionally(new CompletionException(e));
            }
        });
        return result;
    }

    /** Interrompe l'istruzione in corso, se il driver lo permette; le successive non partono. */
    public void cancel() {
        cancelled = true;
        Statement st = running.get();
        if (st != null) {
            try {
                st.cancel();
            } catch (SQLException ignored) {
                // Il driver non sa interrompere: l'istruzione finisce da sé.
            }
        }
    }

    private void guard(boolean confirmed) throws DatabaseException {
        ReadOnlyModeException.check("admin", "l'azione di amministrazione");
        if (profile.readOnly()) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_READ_ONLY, profile.name()));
        }
        if (!confirmed && profile.environment().isProtected()) {
            throw new ConfirmationRequiredException(
                    Explanation.of(EngineProblem.CONFIRM_PROTECTED, profile.name(), profile.environment()),
                    StatementKind.DDL);
        }
    }

    private int runNow(List<AdminStatement> list, Consumer<String> out) throws DatabaseException {
        Connection c = opener.open();
        ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.ADMIN);
        int done = 0;
        try {
            c.setAutoCommit(true);
            for (AdminStatement st : list) {
                if (cancelled) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.ADMIN_INTERRUPTED, done,
                            list.size()));
                }
                out.accept("> " + st.shown());
                long start = System.nanoTime();
                try {
                    execute(c, st, out);
                } catch (SQLException e) {
                    // Il messaggio del database può ripetere l'istruzione: senza segreti e senza causa,
                    // che finirebbe con il testo vero in un log.
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.ADMIN_FAILED, done + 1,
                            list.size(), st.shown(), st.scrub(e.getMessage())),
                            e.getSQLState(), e.getErrorCode(), null);
                }
                done++;
                out.accept("  (" + (System.nanoTime() - start) / 1_000_000 + " ms)");
            }
            return done;
        } catch (SQLException e) {
            throw DatabaseException.of(e);
        } finally {
            ConnectionHealth.closeQuietly(c);
            if (done > 0) {
                try {
                    executed.run();
                } catch (RuntimeException e) {
                    // Chi ascolta non deve cambiare l'esito dell'esecuzione.
                }
            }
        }
    }

    private void execute(Connection c, AdminStatement st, Consumer<String> out) throws SQLException {
        try (Statement statement = c.createStatement()) {
            running.set(statement);
            try {
                boolean rows = statement.execute(executable(st.sql()));
                for (int guard = 0; guard < 64; guard++) {
                    warnings(statement.getWarnings(), st, out);
                    statement.clearWarnings();
                    if (rows) {
                        try (ResultSet rs = statement.getResultSet()) {
                            rows(rs, st, out);
                        }
                    } else {
                        int count = statement.getUpdateCount();
                        if (count == -1) {
                            break;
                        }
                        if (count > 0) {
                            out.accept("  " + count + " righe");
                        }
                    }
                    rows = statement.getMoreResults();
                }
                warnings(c.getWarnings(), st, out);
                c.clearWarnings();
            } finally {
                running.set(null);
            }
        }
    }

    /**
     * Il testo da mandare al driver: senza il punto e virgola finale, che
     * alcuni driver rifiutano, tranne che in un blocco procedurale
     * ({@code … END;}), dove fa parte della sintassi.
     */
    static String executable(String sql) {
        String s = sql.strip();
        if (s.toUpperCase(java.util.Locale.ROOT).matches("(?s).*\\bEND\\s*;$")) {
            return s;
        }
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return s;
    }

    private static void warnings(SQLWarning w, AdminStatement st, Consumer<String> out) {
        int n = 0;
        for (SQLWarning x = w; x != null && n < 1000; x = x.getNextWarning(), n++) {
            if (x.getMessage() != null && !x.getMessage().isBlank()) {
                out.accept("  " + st.scrub(x.getMessage().strip()));
            }
        }
    }

    private static void rows(ResultSet rs, AdminStatement st, Consumer<String> out) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int n = md.getColumnCount();
        List<String> header = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            header.add(md.getColumnLabel(i));
        }
        out.accept("  " + String.join(" | ", header));
        int count = 0;
        while (rs.next()) {
            if (count++ >= MAX_OUTPUT_ROWS) {
                continue;
            }
            List<String> row = new ArrayList<>(n);
            for (int i = 1; i <= n; i++) {
                String v = rs.getString(i);
                row.add(v == null ? "NULL" : st.scrub(v));
            }
            out.accept("  " + String.join(" | ", row));
        }
        if (count > MAX_OUTPUT_ROWS) {
            out.accept("  … " + (count - MAX_OUTPUT_ROWS) + " righe in più non mostrate");
        }
    }
}
