package deer.client.app.transfer;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.PartialFile;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Una query scritta in un file riga per riga. Chi la chiede non aspetta mai il
 * file: si apre prima di eseguire la query, si scrive e si chiude in
 * background. Il file prende il nome scelto solo quando è completo
 * ({@link PartialFile}).
 */
public final class StreamedExport {
    /** Apre lo scrittore di un formato. */
    @FunctionalInterface
    public interface Opener {
        /** @param file dove scrivere, che non è ancora il file scelto dall'utente */
        RowWriter open(Path file) throws IOException;
    }

    private static final Executor BACKGROUND = Thread::startVirtualThread;

    private final Path target;
    private final Opener opener;
    private final Function<List<ColumnInfo>, UnaryOperator<List<Object>>> mask;
    private final AtomicLong rows;
    private final boolean leaveIncomplete;
    private final CompletableFuture<Long> result = new CompletableFuture<>();
    private volatile boolean cancelled;
    private DatabaseSession streaming;
    private volatile Path incomplete;

    /**
     * @param target il file scelto
     * @param mask date le colonne, come si scrive ogni riga: le colonne sensibili mascherate
     * @param rows cresce a ogni riga scritta
     * @param leaveIncomplete vero se un export annullato lascia le righe già scritte ({@link #incomplete()})
     */
    public StreamedExport(Path target, Opener opener,
            Function<List<ColumnInfo>, UnaryOperator<List<Object>>> mask, AtomicLong rows, boolean leaveIncomplete) {
        this.target = target;
        this.opener = opener;
        this.mask = mask;
        this.rows = rows;
        this.leaveIncomplete = leaveIncomplete;
    }

    /**
     * Comincia; si chiama una volta.
     *
     * @return le righe scritte, quando il file è completo e chiuso
     */
    public CompletableFuture<Long> run(CompletableFuture<DatabaseSession> session, String sql, ExecutionOptions exec) {
        session.thenAcceptAsync(s -> write(s, sql, exec), BACKGROUND).whenComplete((done, e) -> {
            if (e != null) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    /**
     * Annulla. Prima che la query cominci, anche con il file fermo, il
     * risultato finisce subito; ciò che si apre dopo si chiude e si toglie.
     */
    public void cancel() {
        DatabaseSession running;
        synchronized (this) {
            cancelled = true;
            running = streaming;
        }
        if (running == null) {
            result.completeExceptionally(new CancellationException());
        } else {
            running.cancel();
        }
    }

    public boolean cancelled() {
        return cancelled;
    }

    /** Dopo un annullamento, il file con le righe già scritte; {@code null} se non ce n'è. */
    public Path incomplete() {
        return incomplete;
    }

    private void write(DatabaseSession session, String sql, ExecutionOptions exec) {
        PartialFile file;
        RowWriter writer;
        try {
            if (cancelled) {
                return;
            }
            file = PartialFile.of(target);
            try {
                writer = opener.open(file.path());
            } catch (IOException | RuntimeException e) {
                file.discard();
                throw e;
            }
        } catch (IOException e) {
            failWrite(e);
            return;
        }
        if (!begin(session)) {
            // Annullato mentre il file si apriva: chi l'ha chiesto ha già la risposta, resta da togliere il file.
            closeQuietly(writer);
            file.discard();
            return;
        }
        CompletableFuture<Long> stream;
        try {
            stream = session.stream(sql, exec.withWholeValues(true), sink(writer));
        } catch (RuntimeException e) {
            stream = CompletableFuture.failedFuture(e);
        }
        stream.whenCompleteAsync((n, e) -> finish(file, writer, n, e), BACKGROUND);
    }

    /** Da qui un annullamento ferma la query. Falso se è già arrivato. */
    private synchronized boolean begin(DatabaseSession session) {
        if (cancelled) {
            return false;
        }
        streaming = session;
        return true;
    }

    private static void closeQuietly(RowWriter writer) {
        try {
            writer.close();
        } catch (IOException | RuntimeException ignored) {
            // Non c'era niente da scrivere.
        }
    }

    private RowSink sink(RowWriter writer) {
        return new RowSink() {
            private UnaryOperator<List<Object>> masked = UnaryOperator.identity();

            @Override
            public void start(List<ColumnInfo> columns) throws IOException {
                checkCancelled();
                masked = mask.apply(columns);
                writer.start(columns);
            }

            @Override
            public void row(List<Object> values) throws IOException {
                checkCancelled();
                writer.row(masked.apply(values));
                rows.incrementAndGet();
            }

            @Override
            public void end() throws IOException {
                writer.end();
            }
        };
    }

    /** La sessione dimentica un annullamento arrivato prima che cominci a eseguire. */
    private void checkCancelled() {
        if (cancelled) {
            throw new CancellationException();
        }
    }

    private void finish(PartialFile file, RowWriter writer, Long written, Throwable error) {
        Throwable failure = error;
        try {
            writer.close();
        } catch (IOException | RuntimeException e) {
            // Chiudere scrive le ultime righe: se non riesce il file non è completo.
            failure = failure == null ? e : failure;
        }
        try {
            if (failure == null) {
                file.keep();
            } else if (cancelled && leaveIncomplete) {
                incomplete = file.leave();
            } else {
                file.discard();
            }
        } catch (IOException | RuntimeException e) {
            failure = failure == null ? e : failure;
        }
        if (failure == null) {
            result.complete(written);
        } else {
            failWrite(failure);
        }
    }

    private void failWrite(Throwable failure) {
        result.completeExceptionally(Fx.unwrap(failure) instanceof AccessDeniedException denied
                ? writeDenied(denied) : failure);
    }

    /** Aggiunge il motivo al percorso riportato dal file system. */
    static IOException writeDenied(AccessDeniedException denied) {
        return new IOException(I18n.t("export.writeDenied") + "\n" + Fx.message(denied), denied);
    }
}
