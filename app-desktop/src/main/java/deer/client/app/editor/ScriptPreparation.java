package deer.client.app.editor;

import deer.client.app.sqleditor.ScriptCommands;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.ScriptFiles;
import deer.client.app.save.WriteBehind;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlStatement;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.ReplacingWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * I file che servono prima di eseguire un'istruzione, fuori dal thread JavaFX: quelli di {@code @include} da
 * leggere, quello di {@code @export} da aprire.
 */
final class ScriptPreparation {
    private ScriptPreparation() {}

    /**
     * Le istruzioni con ogni {@code @include} sostituito. Un file che ha ancora
     * scritture in coda si legge dopo, con il loro testo; se il salvataggio
     * fallisce, niente si esegue ({@link FileTurns.SaveFailed}).
     *
     * @param executor dove leggere; non il thread JavaFX
     */
    static CompletableFuture<List<SqlStatement>> include(WriteBehind writes, Executor executor,
            List<SqlStatement> statements, Path script, SqlFlavor flavor) {
        var saves = FileTurns.pendingSaves(writes);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return ScriptCommands.expandIncludes(statements, script, flavor, file -> {
                    try {
                        return FileTurns.submitAfterSaves(writes, saves, file, () -> {
                            ScriptFiles.require(file);
                            return ScriptFiles.read(file);
                        }).join();
                    } catch (CompletionException e) {
                        if (e.getCause() instanceof NoSuchFileException missing) {
                            throw missing;
                        }
                        // Non è un file che non si legge: passa com'è, con il suo testo.
                        if (e.getCause() instanceof IOException io && !(io instanceof FileTurns.SaveFailed)) {
                            throw io;
                        }
                        throw e;
                    }
                });
            } catch (ScriptCommands.CommandException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    /**
     * La cartella, se manca, e lo scrittore di un {@code @export}. Il file scelto
     * cambia solo a export riuscito. Il passo resta nella coda del file
     * anche quando nessuno lo aspetta più, quindi prima di aprire guarda
     * {@code abandoned}.
     *
     * @param abandoned vero se l'esecuzione è stata annullata
     * @return lo scrittore; {@code null} se annullata prima di aprire, con il file com'era
     */
    static CompletableFuture<ReplacingWriter> openExport(WriteBehind writes, ScriptCommands.ExportTarget target,
            ExportOptions options, java.util.function.Function<Throwable, String> failure, AtomicBoolean abandoned) {
        return FileTurns.submit(writes, target.file(), () -> {
            try {
                if (!abandoned.get() && target.file().getParent() != null) {
                    Files.createDirectories(target.file().getParent());
                }
                return abandoned.get() ? null : ReplacingWriter.open(target.file(),
                        part -> Exporters.open(target.format(), part, options));
            } catch (IOException e) {
                throw new IOException(failure.apply(e), e);
            }
        });
    }
}
