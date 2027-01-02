package deer.client.app.tools;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PasswordPrompt;
import deer.client.app.PluginNames;
import deer.client.app.network.RouteSecretsPrompt;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.OpenWindows;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.JsonFileStore;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.NativeTool;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import deer.client.engine.RouteSecrets;
import deer.client.platform.CredentialException;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Backup e ripristino con gli strumenti nativi del motore, dichiarati dal
 * plugin ({@code backupTool}/{@code restoreTool}): l'eseguibile si cerca
 * nella cartella scelta e poi nel PATH, l'output compare nella finestra.
 * La password passa nell'ambiente del processo, mai negli argomenti; con il
 * tunnel SSH lo strumento si collega alla porta locale del tunnel.
 */
public final class BackupDialog {
    /** La cartella degli strumenti scelta dall'utente, ricordata tra le sessioni. */
    public record ToolsFolder(String folder) {}

    private BackupDialog() {}

    /** Apre la finestra per il backup ({@code restore} falso) o il ripristino. */
    public static void show(AppContext app, ConnectionProfile profile, boolean restore) {
        if (!restore && AdminGuard.refuseExport()) {
            return;
        }
        if (restore && deer.client.app.readonly.ReadOnlyNotice.blocked("restore")) {
            return;
        }
        if (OpenWindows.front(BackupDialog.class, profile, restore)) {
            return;
        }
        String title = restore ? I18n.t("tools.restore.title", profile.name())
                : I18n.t("tools.backup.title", profile.name());
        DatabasePlugin plugin;
        try {
            plugin = app.connectionFactory().plugin(profile);
        } catch (DatabaseException e) {
            Fx.error(title, e);
            return;
        }
        if (!restore && plugin.serverBackup().isPresent()) {
            ServerBackupDialog.show(app, profile, plugin.serverBackup().get());
            return;
        }
        if (plugin.dataPump().isPresent()) {
            DataPumpDialog.show(app, profile, plugin.dataPump().get(), restore);
            return;
        }
        Optional<NativeTool> tool = restore ? plugin.restoreTool() : plugin.backupTool();
        if (tool.isEmpty()) {
            Fx.info(title, I18n.t("tools.backup.unsupported", PluginNames.of(plugin)));
            return;
        }
        JsonFileStore<ToolsFolder> store = new JsonFileStore<>(app.platform().directories().config()
                .resolve("native-tools.json"), ToolsFolder.class);
        TextField folder = new TextField();
        folder.setPromptText(I18n.t("tools.backup.folderHint"));
        Button chooseFolder = new Button(I18n.t("conn.browse"));
        chooseFolder.setOnAction(e -> {
            File d = FileDialogs.directory(FileDialogs.Kind.OTHER, new DirectoryChooser(), Fx.owner());
            if (d != null) {
                folder.setText(d.getAbsolutePath());
            }
        });
        TextField file = new TextField();
        // Il percorso per cui la finestra di sistema ha già chiesto se sostituire il file.
        String[] agreed = {null};
        Button chooseFile = new Button(I18n.t("conn.browse"));
        chooseFile.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            File f = restore ? FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, Fx.owner())
                    : FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
            if (f != null) {
                file.setText(f.getAbsolutePath());
                agreed[0] = f.getAbsolutePath();
            }
        });
        HBox.setHgrow(folder, Priority.ALWAYS);
        HBox.setHgrow(file, Priority.ALWAYS);
        TextArea output = new TextArea();
        output.setEditable(false);
        output.getStyleClass().add("tool-output");
        Label status = new Label(ExplanationTexts.text(tool.get().description()));
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        Button run = new Button(restore ? I18n.t("tools.restore.run") : I18n.t("tools.backup.run"));
        // Invio avvia il backup; il ripristino, che scrive nel database, si avvia solo dal suo pulsante.
        run.setDefaultButton(!restore);
        // Prima si legge la cartella dell'ultima volta; se intanto l'utente ne ha scritta una, vale la sua.
        run.setDisable(true);
        Fx.on(FileTurns.submit(app.writes(), store.file(), () -> store.read().map(ToolsFolder::folder)), read -> {
            read.filter(f -> folder.getText().isEmpty()).ifPresent(folder::setText);
            run.setDisable(false);
        }, e -> run.setDisable(false));
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        Label program = new Label(tool.get().program());
        form.addRow(0, new Label(I18n.t("tools.connection")), new Label(profile.name()));
        form.addRow(1, new Label(I18n.t("tools.backup.program")), program);
        form.addRow(2, new Label(I18n.t("tools.backup.folder")), new HBox(6, folder, chooseFolder));
        form.addRow(3, new Label(I18n.t("tools.backup.file")), new HBox(6, file, chooseFile));
        GridPane.setHgrow(folder.getParent(), Priority.ALWAYS);
        VBox root = new VBox(10, form, new HBox(8, run, cancel), output, status);
        VBox.setVgrow(output, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 760, 520);
        OpenWindows.opened(stage, BackupDialog.class, profile, restore);
        NativeToolRunner[] current = {null};
        cancel.setOnAction(e -> {
            if (current[0] != null) {
                current[0].cancel();
            }
        });
        stage.setOnHidden(e -> cancel.fire());
        if (restore) {
            // Il programma dipende dal contenuto del file: la finestra lo dice appena c'è il percorso.
            file.textProperty().addListener((observed, old, text) -> Fx.on(CompletableFuture.supplyAsync(
                    () -> toolFor(plugin, profile, tool.get(), text.strip()), app.background()), chosen -> {
                        if (text.equals(file.getText()) && !chosen.program().equals(program.getText())) {
                            program.setText(chosen.program());
                            if (cancel.isDisabled()) {
                                status.setText(ExplanationTexts.text(chosen.description()));
                            }
                        }
                    }, e -> {
                        // Un percorso incompleto o un file che non si legge: l'errore esce premendo «Ripristina».
                    }));
        }
        run.setOnAction(e -> {
            if (file.getText().isBlank()) {
                Fx.error(title, I18n.t("tools.backup.noFile"));
                return;
            }
            String chosen = folder.getText().strip();
            String path = file.getText().strip();
            // File e PATH si guardano fuori dal thread JavaFX: possono stare in cartelle di rete.
            run.setDisable(true);
            Fx.on(CompletableFuture.supplyAsync(() -> {
                NativeTool used = restore ? toolFor(plugin, profile, tool.get(), path) : tool.get();
                return new Found(used, NativeCommand.locate(used, chosen.isEmpty() ? null : Path.of(chosen)),
                        restore && interrupted(plugin, Path.of(path)), !restore && Files.isRegularFile(Path.of(path)));
            }, app.background()), found -> {
                Optional<Path> exe = found.executable();
                // Il nome trovato: uno strumento si può installare con nomi diversi.
                program.setText(exe.map(p -> p.getFileName().toString()).orElse(found.tool().program()));
                run.setDisable(false);
                if (!stage.isShowing()) {
                    return;
                }
                if (exe.isEmpty()) {
                    Fx.error(title, I18n.t("tools.backup.notFound", String.join(" / ", found.tool().names())));
                    return;
                }
                // Se non si scrive, la cartella si richiede la prossima volta: il backup va avanti lo stesso.
                Fx.on(FileTurns.submit(app.writes(), store.file(), () -> {
                    store.write(new ToolsFolder(chosen));
                    return null;
                }), done -> { }, ex -> output.appendText(Fx.message(ex) + "\n"));
                if (restore && deer.client.app.readonly.ReadOnlyNotice.blocked("restore")) {
                    return;
                }
                if (restore && !Fx.confirm(title, (found.interrupted() ? I18n.t("tools.restore.interrupted") + "\n\n"
                        : "") + I18n.t("tools.restore.confirm", path, profile.name()))) {
                    return;
                }
                // Un percorso scritto a mano non è passato dalla finestra che chiede se sostituire il file.
                if (found.exists() && !path.equals(agreed[0])
                        && !Fx.confirm(title, I18n.t("tools.backup.replace", path))) {
                    return;
                }
                // Il sì vale per questo backup: il prossimo sostituirebbe quello appena fatto.
                agreed[0] = null;
                // La strada è quella della connessione o del suo profilo di rete, con jump host e proxy.
                NetworkProfileStore.Resolved resolved;
                try {
                    resolved = app.networkProfiles().resolve(profile);
                } catch (IOException ex) {
                    Fx.error(title, ex);
                    return;
                }
                output.clear();
                run.setDisable(true);
                status.setText(I18n.t("tools.backup.running", exe.get()));
                Path target = Path.of(path);
                Fx.on(secrets(app, profile, plugin, resolved, stage::isShowing), needed -> {
                    if (needed.isEmpty() || !stage.isShowing()) {
                        needed.ifPresent(Needed::close);
                        run.setDisable(false);
                        status.setText("");
                        return;
                    }
                    NativeToolRunner runner = new NativeToolRunner();
                    current[0] = runner;
                    cancel.setDisable(false);
                    AtomicReference<Explanation> problem = new AtomicReference<>();
                    Function<Path, CompletableFuture<Integer>> tooling = to -> start(app, runner, found.tool(), exe.get(),
                            resolved.profile(), plugin.defaultPort(), to, needed.get(), line -> {
                                if (!restore) {
                                    plugin.backupToolProblem(line).ifPresent(problem::set);
                                }
                                Fx.later(() -> output.appendText(line + "\n"));
                            });
                    if (!restore) {
                        Fx.on(BackupFile.write(target, tooling, app.background()), result -> {
                            run.setDisable(false);
                            cancel.setDisable(true);
                            boolean cancelled = runner.cancelled();
                            String message = outcome(result, cancelled);
                            Explanation detail = problem.get();
                            if (!cancelled && result.error() == null && !result.ok() && detail != null) {
                                message += "\n" + ExplanationTexts.text(detail);
                            }
                            status.setText(message);
                            if (result.error() != null && !runner.cancelled()) {
                                Fx.error(title, result.error());
                            }
                        }, ex -> {
                            needed.get().close();
                            run.setDisable(false);
                            cancel.setDisable(true);
                            status.setText("");
                            Fx.error(title, ex);
                        });
                        return;
                    }
                    Fx.on(tooling.apply(target).whenComplete((code, ex) ->
                            // Il ripristino cambia la struttura fuori dalle sessioni di Deer Client: i metadati
                            // condivisi del profilo sono vecchi, anche se si è fermato a metà.
                            app.sessions().metadataCache(profile.id()).invalidate()), code -> {
                        run.setDisable(false);
                        cancel.setDisable(true);
                        status.setText(code == 0 ? I18n.t("tools.backup.ok", target)
                                : I18n.t("tools.restore.failed", code));
                    }, ex -> {
                        if (runner.cancelled()) {
                            run.setDisable(false);
                            cancel.setDisable(true);
                            status.setText(I18n.t("tools.restore.cancelled"));
                            return;
                        }
                        run.setDisable(false);
                        cancel.setDisable(true);
                        status.setText("");
                        Fx.error(title, ex);
                    });
                }, ex -> {
                    run.setDisable(false);
                    status.setText("");
                    Fx.error(title, ex);
                });
            }, ex -> {
                run.setDisable(false);
                Fx.error(title, ex);
            });
        });
    }

    /**
     * Lo strumento da usare, il suo eseguibile, se si trova, se il file da
     * ripristinare è un backup interrotto e se quello da scrivere c'è già.
     */
    private record Found(NativeTool tool, Optional<Path> executable, boolean interrupted, boolean exists) {}

    private static boolean interrupted(DatabasePlugin plugin, Path file) {
        try {
            return plugin.interruptedBackup(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Com'è finito il backup e, se non è riuscito, che cosa è rimasto sul disco. */
    static String outcome(BackupFile.Result result, boolean cancelled) {
        if (result.ok()) {
            return I18n.t("tools.backup.ok", result.file());
        }
        String left = switch (result.left()) {
            case PREVIOUS -> I18n.t("tools.backup.left.previous", result.file());
            case NOTHING -> I18n.t("tools.backup.left.nothing");
            case INCOMPLETE -> I18n.t("tools.backup.left.incomplete", result.file());
            case ASIDE -> I18n.t("tools.backup.left.aside", result.file());
        };
        if (cancelled) {
            return I18n.t("tools.backup.cancelled") + " " + left;
        }
        return result.error() != null ? left : I18n.t("tools.backup.failed", result.code()) + ". " + left;
    }

    /** Lo strumento per ripristinare quel file; legge il file, quindi fuori dal thread JavaFX. */
    private static NativeTool toolFor(DatabasePlugin plugin, ConnectionProfile profile, NativeTool declared,
            String path) {
        if (path.isEmpty()) {
            return declared;
        }
        try {
            return plugin.restoreTool(profile, Path.of(path)).orElse(declared);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** La password del database e i segreti della strada, da chiudere quando il comando è partito. */
    private record Needed(Secret password, RouteSecrets route) implements AutoCloseable {
        @Override
        public void close() {
            password.close();
            route.close();
        }
    }

    /** Apre la strada fino al database e lancia il comando; la strada resta aperta finché non finisce. */
    private static CompletableFuture<Integer> start(AppContext app, NativeToolRunner runner, NativeTool tool, Path exe,
            ConnectionProfile profile, int port, Path target, Needed needed, Consumer<String> output) {
        return app.inBackground(() -> app.connectionFactory().route(profile, needed.route())).thenCompose(route -> {
            NativeCommand command;
            try {
                command = NativeCommand.build(tool, exe, route.effectiveProfile(), port, target,
                        needed.password().chars());
            } catch (DatabaseException ex) {
                route.close();
                return CompletableFuture.failedFuture(ex);
            } finally {
                needed.close();
            }
            return runner.start(command, output).whenComplete((code, ex) -> route.close());
        }).whenComplete((code, ex) -> needed.close());
    }

    /**
     * La password e i segreti della strada: l'archivio delle password del
     * sistema può fermarsi, e si legge fuori dal thread JavaFX.
     *
     * @return vuoto se l'utente annulla
     */
    private static CompletableFuture<Optional<Needed>> secrets(AppContext app, ConnectionProfile profile,
            DatabasePlugin plugin, NetworkProfileStore.Resolved resolved, BooleanSupplier wanted) {
        return password(app, profile, plugin, wanted).thenCompose(password -> password.isEmpty()
                ? CompletableFuture.completedFuture(Optional.empty())
                : RouteSecretsPrompt.obtain(app, resolved, wanted).thenApply(route -> route.map(r ->
                        new Needed(password.get(), r))).whenComplete((needed, e) -> {
                            if (e != null || needed.isEmpty()) {
                                password.get().close();
                            }
                        }));
    }

    /** La password del database: dalla memoria, dall'archivio o chiesta dicendo perché; vuoto se l'utente annulla. */
    private static CompletableFuture<Optional<Secret>> password(AppContext app, ConnectionProfile profile,
            DatabasePlugin plugin, BooleanSupplier wanted) {
        // Con l'accesso aziendale lo strumento riceve il gettone, nella stessa variabile della password.
        if (profile.options().signIn().token()) {
            return app.inBackground(() -> {
                char[] token = app.signIn().token(profile, true, () -> !wanted.getAsBoolean());
                try (var secret = Secret.of(new String(token))) {
                    return Optional.of(Secret.of(secret.reveal()));
                } finally {
                    java.util.Arrays.fill(token, '\0');
                }
            });
        }
        if (plugin.fileBased() || profile.user().isEmpty()) {
            return CompletableFuture.completedFuture(Optional.of(Secret.of("")));
        }
        return app.inBackground(() -> app.credentials().password(profile)).thenCompose(known -> known.isPresent()
                ? CompletableFuture.completedFuture(known)
                : app.questions().ask(() -> wanted.getAsBoolean() ? PasswordPrompt.ask(
                        passwordRequest(profile), I18n.t("tools.ssh.save"))
                        : Optional.<PasswordPrompt.Answer>empty())
                        .thenCompose(answer -> app.inBackground(() -> kept(app, profile, answer))));
    }

    /** Che password serve e perché si chiede, anche con la connessione aperta. */
    static String passwordRequest(ConnectionProfile profile) {
        return I18n.t("tools.backup.askPassword", profile.user(), profile.name()) + "\n\n"
                + I18n.t(profile.options().hooks().credentialCommand().present() ? "tools.backup.whyCommand"
                        : "tools.backup.whyPassword");
    }

    /** Salva la password scritta, se l'utente l'ha chiesto. */
    private static Optional<Secret> kept(AppContext app, ConnectionProfile profile,
            Optional<PasswordPrompt.Answer> answer) throws CredentialException {
        if (answer.isPresent() && answer.get().save()) {
            try {
                app.credentials().remember(profile, answer.get().password());
            } catch (CredentialException e) {
                answer.get().password().close();
                throw e;
            }
        }
        return answer.map(PasswordPrompt.Answer::password);
    }
}
