package deer.client.app.save;

import deer.client.app.Fx;
import deer.client.app.shell.BackgroundTasks;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Il lavoro su un file scelto dall'utente, come un export o il valore di una
 * cella, fuori dal thread JavaFX. Un lavoro alla volta per file, con i
 * turni di {@link FileTurns}, che la chiusura dell'app aspetta; intanto si vede
 * tra le attività in background.
 *
 * <p>Il passo si completa anche se la finestra si chiude: non deve catturarla.
 */
public final class FileWork {
    private final WriteBehind writes;
    private final BackgroundTasks tasks;

    public FileWork(WriteBehind writes, BackgroundTasks tasks) {
        this.writes = writes;
        this.tasks = tasks;
    }

    /** Fuori dall'applicazione, come nelle prove: nessuno aspetta il lavoro alla chiusura e non si vede. */
    public static FileWork alone() {
        return new FileWork(new WriteBehind(), new BackgroundTasks());
    }

    /**
     * Come {@link #run}, senza annullamento, per chi mostra l'esito
     * all'utente.
     *
     * @param title il titolo dell'attività e dell'errore, se c'è
     * @param done riceve ciò che dà il passo, sul thread JavaFX
     */
    public <T> void show(String title, Path file, FileTurns.Step<T> step, Consumer<T> done) {
        Fx.on(run(title, file, null, step), done, e -> Fx.error(title, e));
    }

    /** Scrive in UTF-8 un testo già pronto. */
    public void write(String title, Path file, String text, Runnable done) {
        show(title, file, () -> Files.writeString(file, text, StandardCharsets.UTF_8), written -> done.run());
    }

    /**
     * Mette in coda un passo sul file.
     *
     * @param title il titolo dell'attività
     * @param cancel che cosa fare se l'utente annulla l'attività; {@code null} se non si può annullare
     * @return ciò che dà il passo, o il suo errore. Con l'annullamento finisce subito con una
     *     {@link CancellationException}, anche se il file è fermo; il turno del file finisce con il passo
     */
    public <T> CompletableFuture<T> run(String title, Path file, Runnable cancel, FileTurns.Step<T> step) {
        CompletableFuture<T> result = new CompletableFuture<>();
        BackgroundTasks.Task task = tasks.start(title, cancel == null ? null : () -> {
            cancel.run();
            result.completeExceptionally(new CancellationException());
        });
        FileTurns.submit(writes, file, step).whenComplete((value, e) -> {
            if (e == null) {
                task.done("");
                result.complete(value);
            } else {
                task.failed(e);
                result.completeExceptionally(e);
            }
        });
        return result;
    }
}
