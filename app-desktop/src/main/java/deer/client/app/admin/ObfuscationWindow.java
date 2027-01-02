package deer.client.app.admin;

import deer.client.app.ui.A11y;
import deer.client.app.AppContext;
import deer.client.app.shell.FileDialogs;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.Obfuscation;
import deer.client.db.DatabaseException;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

/**
 * Offuscamento del sorgente: prima lo salva, lo rilegge e lo confronta, e solo
 * per gli oggetti salvati apre l'anteprima della sostituzione.
 */
final class ObfuscationWindow {
    private record Item(String owner, String name, String type) {}

    private record Saved(List<AdminStatement> statements, String report) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final Obfuscation dialect;
    private final Consumer<String> editor;
    private final ListView<Item> list = new ListView<>();
    private final CheckBox specifications = new CheckBox(I18n.t("obfuscate.specifications"));
    private final Label status = new Label();
    private final Button run = new Button(I18n.t("obfuscate.run"));
    private final Button export = new Button(I18n.t("obfuscate.toFile"));
    private Stage stage;

    private ObfuscationWindow(AppContext app, ConnectionProfile profile, Obfuscation dialect,
            Consumer<String> editor) {
        this.app = app;
        this.profile = profile;
        this.dialect = dialect;
        this.editor = editor;
    }

    static void show(AppContext app, ConnectionProfile profile, Obfuscation dialect, Consumer<String> editor) {
        if (OpenWindows.find(ObfuscationWindow.class, profile).isPresent()) {
            return;
        }
        ObfuscationWindow w = new ObfuscationWindow(app, profile, dialect, editor);
        w.build();
        OpenWindows.opened(w.stage, w, profile);
    }

    private void build() {
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(Item item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.type() + "  " + item.name()
                        + (dialect.allowed(item.type()) ? "" : "  (" + I18n.t("obfuscate.notAllowed") + ")"));
            }
        });
        A11y.name(list, I18n.t("obfuscate.objects"));
        run.setOnAction(e -> run());
        export.setOnAction(e -> toFile());
        run.setDisable(profile.readOnly());
        Label note = new Label(I18n.t("obfuscate.note"));
        note.setWrapText(true);
        status.setWrapText(true);
        if (profile.readOnly()) {
            status.setText(I18n.t("objects.readOnlyConnection"));
        }
        VBox root = new VBox(8, note, list, specifications, new javafx.scene.layout.HBox(8, run, export), status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(list, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("obfuscate.window.title", profile.name()), root, 640, 560);
        load();
    }

    private void load() {
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(dialect.listSql(), 5000);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }),
                rows -> list.getItems().setAll(rows.rows().stream()
                        .map(r -> new Item(r.get(0), r.get(1), r.get(2))).toList()),
                e -> status.setText(Fx.message(e)));
    }

    /** I file offuscati in una cartella a parte: il database si legge soltanto, gli originali non si toccano. */
    private void toFile() {
        List<Item> chosen = List.copyOf(list.getSelectionModel().getSelectedItems());
        if (chosen.isEmpty()) {
            return;
        }
        File directory = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), stage);
        if (directory == null) {
            return;
        }
        boolean withSpecifications = specifications.isSelected();
        Path folder = directory.toPath().resolve("offuscati-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        export.setDisable(true);
        CompletableFuture<String> work = app.sessions().connect(profile).thenApplyAsync(s -> {
            StringBuilder report = new StringBuilder();
            for (Item item : chosen) {
                String label = item.type() + " " + item.name();
                try {
                    List<String> lines = !dialect.allowed(item.type())
                            || dialect.specification(item.type()) && !withSpecifications ? List.of()
                                    : s.metadata()
                                            .query(dialect.sourceSql(item.owner(), item.name(), item.type()),
                                                    1_000_000)
                                            .join().rows().stream().map(r -> r.get(0) == null ? "" : r.get(0))
                                            .toList();
                    if (lines.isEmpty() || dialect.obfuscated(lines)) {
                        report.append(I18n.t("obfuscate.skipped", label)).append('\n');
                        continue;
                    }
                    String wrapped = String.join("", s.metadata().query(dialect.wrappedSql(lines), 100_000).join()
                            .rows().stream().map(r -> r.get(0)).toList());
                    Files.createDirectories(folder);
                    Files.writeString(folder.resolve((item.name() + "." + item.type())
                            .replaceAll("[^\\w.$#-]", "_") + ".plb"), wrapped.stripTrailing() + "\n/\n",
                            StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                } catch (DatabaseException e) {
                    throw new java.util.concurrent.CompletionException(e);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } catch (java.util.concurrent.CompletionException e) {
                    // Un oggetto che il server rifiuta non ferma gli altri.
                    report.append(label).append(": ").append(Fx.message(e)).append('\n');
                }
            }
            return report.toString();
        });
        Fx.on(work, report -> {
            export.setDisable(false);
            status.setText(report + I18n.t("obfuscate.written", folder));
        }, e -> {
            export.setDisable(false);
            status.setText(Fx.message(e));
        });
    }

    private void run() {
        List<Item> chosen = List.copyOf(list.getSelectionModel().getSelectedItems());
        if (chosen.isEmpty()) {
            return;
        }
        File directory = FileDialogs.directory(FileDialogs.Kind.SCRIPT, new DirectoryChooser(), stage);
        if (directory == null) {
            return;
        }
        boolean withSpecifications = specifications.isSelected();
        Path folder = directory.toPath().resolve("originali-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        run.setDisable(true);
        CompletableFuture<Saved> work = app.sessions().connect(profile).thenApplyAsync(s -> {
            List<AdminStatement> statements = new ArrayList<>();
            StringBuilder report = new StringBuilder();
            for (Item item : chosen) {
                String label = item.type() + " " + item.name();
                if (!dialect.allowed(item.type())
                        || dialect.specification(item.type()) && !withSpecifications) {
                    report.append(I18n.t("obfuscate.skipped", label)).append('\n');
                    continue;
                }
                try {
                    List<String> lines = s.metadata()
                            .query(dialect.sourceSql(item.owner(), item.name(), item.type()), 1_000_000)
                            .join().rows().stream().map(r -> r.get(0) == null ? "" : r.get(0)).toList();
                    if (lines.isEmpty() || dialect.obfuscated(lines)) {
                        report.append(I18n.t("obfuscate.skipped", label)).append('\n');
                        continue;
                    }
                    String script = dialect.script(lines);
                    Files.createDirectories(folder);
                    Path file = folder.resolve((item.name() + "." + item.type()).replaceAll("[^\\w.$#-]", "_")
                            + ".sql");
                    Files.writeString(file, script, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                    if (!Files.readString(file, StandardCharsets.UTF_8).equals(script)) {
                        report.append(I18n.t("obfuscate.notSaved", label)).append('\n');
                        continue;
                    }
                    statements.addAll(dialect.wrap(item.owner(), item.name(), item.type(), lines));
                } catch (DatabaseException e) {
                    throw new java.util.concurrent.CompletionException(e);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return new Saved(statements, report.toString());
        });
        // Se anche un solo salvataggio fallisce, il database non si tocca.
        Fx.on(work, saved -> {
            run.setDisable(false);
            status.setText(saved.report() + I18n.t("obfuscate.saved", folder));
            if (!saved.statements().isEmpty()) {
                AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("obfuscate.run"),
                        I18n.t("obfuscate.note"), null, saved::statements, List.of()), editor, this::load);
            }
        }, e -> {
            run.setDisable(false);
            status.setText(Fx.message(e));
        });
    }
}
