package deer.client.app.project;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.ProjectPackages;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import deer.client.engine.project.Sensitive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javafx.scene.control.TextArea;

/** L'esecuzione dei programmi installati dall'utente, con il comando e l'uscita nella finestra. */
final class ProjectTools {
    private final AppContext app;
    private final TextArea output;
    private NativeToolRunner current;
    private boolean closed;

    ProjectTools(AppContext app, TextArea output) {
        this.app = app;
        this.output = output;
    }

    /** Ferma il programma in corso e non ne avvia altri. */
    void close() {
        closed = true;
        cancel();
    }

    void cancel() {
        if (current != null) {
            current.cancel();
        }
    }

    /**
     * Cerca il programma e lo esegue. Si chiama sul thread dell'interfaccia.
     *
     * @param hidden i valori da non mostrare
     * @return fallisce se il programma manca o finisce con un errore
     */
    CompletableFuture<Void> run(String program, List<String> arguments, List<String> hidden) {
        return app.inBackground(() -> NativeCommand.locate(program, null)).thenCompose(found -> {
            CompletableFuture<Void> done = new CompletableFuture<>();
            Fx.later(() -> {
                if (found.isEmpty() || closed) {
                    done.completeExceptionally(new IOException(I18n.t("proj.noTool", program)));
                    return;
                }
                List<String> command = new ArrayList<>();
                command.add(found.get().toString());
                command.addAll(arguments);
                append("> " + Sensitive.mask(String.join(" ", command), hidden));
                current = new NativeToolRunner();
                current.start(new NativeCommand(command, Map.of()),
                        line -> Fx.later(() -> append(Sensitive.mask(line, hidden)))).whenComplete((code, e) -> {
                            if (e != null) {
                                done.completeExceptionally(e);
                            } else if (code != 0) {
                                done.completeExceptionally(new IOException(I18n.t("proj.toolFailed", program, code)));
                            } else {
                                done.complete(null);
                            }
                        });
            });
            return done;
        });
    }

    /** Costruisce il progetto e restituisce il pacchetto prodotto. La conferma è di chi chiama. */
    CompletableFuture<Path> build(ProjectPackages packages, Path project) {
        return run(packages.buildProgram(), packages.buildArguments(project), List.of())
                .thenCompose(done -> app.inBackground(() -> built(packages, project)));
    }

    private static Path built(ProjectPackages packages, Path project) throws IOException {
        Path bin = project.toAbsolutePath().getParent().resolve("bin");
        String extension = "." + packages.packageExtensions().getFirst();
        String name = project.getFileName().toString().replaceFirst("\\.[^.]*$", "");
        if (Files.isDirectory(bin)) {
            try (Stream<Path> walk = Files.walk(bin)) {
                var found = walk.filter(p -> p.getFileName().toString().equalsIgnoreCase(name + extension))
                        .max(Comparator.comparingLong(p -> p.toFile().lastModified()));
                if (found.isPresent()) {
                    return found.get();
                }
            }
        }
        throw new IOException(I18n.t("proj.noPackage", bin));
    }

    void append(String line) {
        output.appendText(line + "\n");
    }

    /** La conferma prima di costruire: il progetto può eseguire passi scritti da altri. */
    static boolean confirmBuild(ProjectPackages packages, Path project) {
        return Fx.confirm(I18n.t("proj.title"), I18n.t("proj.buildConfirm",
                packages.buildProgram() + " " + String.join(" ", packages.buildArguments(project))));
    }

    static void failed(Consumer<String> status, Throwable error) {
        status.accept("");
        Fx.error(I18n.t("proj.title"), error);
    }
}
