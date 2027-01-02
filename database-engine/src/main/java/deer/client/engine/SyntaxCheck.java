package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.SyntaxProblem;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * La sintassi di uno script controllata dal server senza eseguire nulla, su
 * una connessione a parte che poi si chiude: quella dell'editor non si tocca.
 */
public final class SyntaxCheck {
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private SyntaxCheck() {}

    public static CompletableFuture<List<SyntaxProblem>> run(DatabaseSession session, String script) {
        return run(session, script, new CompletableFuture<>());
    }

    /**
     * Come {@link #run(DatabaseSession, String)}; completando {@code cancel} la connessione a parte si
     * chiude subito e il controllo finisce con un errore.
     */
    public static CompletableFuture<List<SyntaxProblem>> run(DatabaseSession session, String script,
            CompletableFuture<Void> cancel) {
        return CompletableFuture.supplyAsync(() -> {
            try (SideConnection.Lease lease = session.leaseSideConnection()) {
                // Resta con il controllo acceso: si chiude anche dopo un errore.
                lease.discard();
                var connection = lease.connection();
                cancel.thenRunAsync(() -> {
                    try {
                        connection.abort(EXECUTOR);
                    } catch (SQLException ignored) {
                        // Già chiusa: non c'è più niente da fermare.
                    }
                }, EXECUTOR);
                if (cancel.isDone()) {
                    throw new java.util.concurrent.CancellationException();
                }
                return session.plugin().checkSyntax(connection, script);
            } catch (SQLException | DatabaseException e) {
                throw new CompletionException(e);
            }
        }, EXECUTOR);
    }
}
