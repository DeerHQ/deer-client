package deer.client.app.tools;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.transfer.PartialFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * Il file di un backup: lo strumento scrive accanto a quello scelto, che
 * cambia solo quando lo strumento è uscito bene. Un backup annullato, fallito o
 * lasciato a metà alla chiusura dell'app non tocca la copia di prima.
 */
final class BackupFile {
    /** Che cosa c'è sul disco dopo un backup che non è riuscito. */
    enum Left {
        /** Il file di prima, com'era. */
        PREVIOUS,
        /** Niente. */
        NOTHING,
        /** Un file incompleto: quello di {@link Result#file()}. */
        INCOMPLETE,
        /** Il backup completo, che non ha potuto prendere il nome scelto: sta in {@link Result#file()}. */
        ASIDE
    }

    /**
     * Com'è finito lo strumento.
     *
     * @param code il codice d'uscita; zero se il backup è completo
     * @param error l'errore che l'ha fermato, o {@code null}
     * @param left che cosa resta, se non è riuscito
     * @param file il file di cui si parla
     */
    record Result(int code, Throwable error, Left left, Path file) {
        boolean ok() {
            return code == 0 && error == null;
        }
    }

    private BackupFile() {}

    /**
     * Esegue lo strumento.
     *
     * @param target il file scelto
     * @param tool lancia lo strumento che scrive nel file dato, e finisce con il suo codice d'uscita quando il
     *     processo è terminato
     * @param background dove toccare i file; non il thread JavaFX
     */
    static CompletableFuture<Result> write(Path target, Function<Path, CompletableFuture<Integer>> tool,
            Executor background) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return PartialFile.of(target);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, background).thenCompose(file -> {
            CompletableFuture<Integer> run;
            try {
                run = tool.apply(file.path());
            } catch (RuntimeException e) {
                run = CompletableFuture.failedFuture(e);
            }
            return run.handleAsync((code, e) -> finish(target, file, code == null ? -1 : code, e), background);
        });
    }

    private static Result finish(Path target, PartialFile file, int code, Throwable error) {
        Throwable failure = error == null ? null : Fx.unwrap(error);
        if (code == 0 && failure == null && !file.path().equals(target)) {
            try {
                if (Files.size(file.path()) == 0) {
                    failure = new IOException(I18n.t("tools.backup.empty"));
                }
            } catch (IOException e) {
                failure = e;
            }
        }
        if (code == 0 && failure == null) {
            try {
                file.keep();
                return new Result(0, null, null, target);
            } catch (IOException e) {
                // Completo, ma non ha potuto prendere il nome scelto: l'errore dice dov'è.
                return new Result(0, e, Left.ASIDE, file.path());
            }
        }
        file.discard();
        if (Files.exists(file.path())) {
            return new Result(code, failure, Left.INCOMPLETE, file.path());
        }
        return new Result(code, failure, Files.exists(target) ? Left.PREVIOUS : Left.NOTHING, target);
    }
}
