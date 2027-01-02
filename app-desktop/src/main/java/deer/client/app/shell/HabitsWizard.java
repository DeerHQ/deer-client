package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.FavoritesUi;
import deer.client.app.features.SqlTemplate;
import deer.client.app.sqleditor.FavoriteQueries.Favorite;
import deer.client.app.sqleditor.SnippetFiles;
import deer.client.app.tools.ImportFromToolDialog;
import deer.client.app.tools.ImportPreviewDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** Portare in un colpo connessioni, modelli, query preferite e tasti, con il rapporto di ciò che si salta. */
public final class HabitsWizard {
    private HabitsWizard() {}

    /** Ciò che si legge da un file di query preferite o di modelli. */
    private record Read<T>(List<T> found, List<SnippetFiles.Skipped> skipped) {}

    public static void show(AppContext app, Runnable connectionsChanged) {
        if (OpenWindows.front(HabitsWizard.class)) {
            return;
        }
        TextArea report = A11y.name(new TextArea(), I18n.t("habits.report"));
        report.setEditable(false);
        report.setWrapText(true);
        Stage stage = new Stage();
        Button connections = new Button(I18n.t("habits.connections"));
        connections.setOnAction(e -> ImportFromToolDialog.open(app, connectionsChanged, null, null));
        Button snippets = new Button(I18n.t("habits.snippets"));
        snippets.setOnAction(e -> snippets(app, stage, report));
        Button favorites = new Button(I18n.t("habits.favorites"));
        favorites.setOnAction(e -> favorites(app, stage, report));
        Button keys = new Button(I18n.t("habits.keys"));
        // La finestra dei tasti ha gli schemi pronti, i conflitti in anteprima e il ritorno a quelli di prima.
        keys.setOnAction(e -> ShortcutsDialog.show(app.fileWork(), List.of(),
                System.getProperty("os.name", "").startsWith("Mac"), () -> ShellSettings.current()
                        .update(p -> p.withShortcuts(Keymap.overrides()))));
        Label intro = new Label(I18n.t("habits.intro"));
        intro.setWrapText(true);
        VBox root = new VBox(10, intro, new HBox(8, connections, snippets, favorites, keys),
                new Label(I18n.t("habits.report")), report);
        root.setPadding(new Insets(12));
        VBox.setVgrow(report, Priority.ALWAYS);
        Scene scene = new Scene(root, 680, 420);
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("habits.title"));
        OpenWindows.opened(stage, HabitsWizard.class);
        stage.show();
    }

    private static List<File> choose(Stage stage, String... patterns) {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(String.join(", ", patterns), patterns));
        List<File> files = FileDialogs.openMany(FileDialogs.Kind.IMPORT, chooser, stage);
        return files == null ? List.of() : files;
    }

    private static void snippets(AppContext app, Stage stage, TextArea report) {
        List<Path> files = choose(stage, "*.snippet", "*.json").stream().map(File::toPath).toList();
        if (files.isEmpty()) {
            return;
        }
        var reading = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            List<SqlTemplate> found = new ArrayList<>();
            List<SnippetFiles.Skipped> skipped = new ArrayList<>();
            for (Path file : files) {
                try {
                    SnippetFiles.Report r = SnippetFiles.readReport(file);
                    found.addAll(r.snippets());
                    skipped.addAll(r.skipped());
                } catch (IOException | RuntimeException e) {
                    skipped.add(new SnippetFiles.Skipped(String.valueOf(file.getFileName()),
                            SnippetFiles.Skip.UNREADABLE));
                }
            }
            return new Read<>(found, skipped);
        }, app.background()).thenCombine(app.templatesLoading(), java.util.Map::entry);
        Fx.on(reading, pair -> {
            var read = pair.getKey();
            var templates = pair.getValue();
            ImportPreviewDialog.snippets(stage, templates.all(),
                    new SnippetFiles.Report(read.found(), read.skipped())).ifPresent(chosen -> {
                if (!chosen.isEmpty()) {
                    templates.setAll(SnippetFiles.merge(templates.all(), chosen));
                    Fx.on(app.saveTemplates(), x -> { }, e -> Fx.error(I18n.t("habits.title"), e));
                }
                note(report, I18n.t("habits.imported.snippets", chosen.size()), read.skipped());
            });
        }, e -> Fx.error(I18n.t("habits.title"), e));
    }

    private static void favorites(AppContext app, Stage stage, TextArea report) {
        List<Path> files = choose(stage, "*.sql").stream().map(File::toPath).toList();
        if (files.isEmpty()) {
            return;
        }
        var reading = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            List<Favorite> found = new ArrayList<>();
            List<SnippetFiles.Skipped> skipped = new ArrayList<>();
            for (Path file : files) {
                String name = String.valueOf(file.getFileName()).replaceFirst("(?i)\\.sql$", "");
                try {
                    String sql = Files.size(file) > 1024 * 1024 ? null
                            : Files.readString(file, StandardCharsets.UTF_8).replace("\uFEFF", "").strip();
                    if (sql == null) {
                        skipped.add(new SnippetFiles.Skipped(name, SnippetFiles.Skip.UNREADABLE));
                    } else if (sql.isEmpty()) {
                        skipped.add(new SnippetFiles.Skipped(name, SnippetFiles.Skip.NO_TEXT));
                    } else {
                        found.add(new Favorite(null, name, "", sql, null));
                    }
                } catch (IOException e) {
                    skipped.add(new SnippetFiles.Skipped(name, SnippetFiles.Skip.UNREADABLE));
                }
            }
            return new Read<>(found, skipped);
        }, app.background()).thenCombine(FavoritesUi.load(app), java.util.Map::entry);
        Fx.on(reading, pair -> {
            var read = pair.getKey();
            List<Favorite> current = pair.getValue().all();
            ImportPreviewDialog.ask(stage, I18n.t("habits.title"),
                    ImportPreviewDialog.compare(current, read.found(), Favorite::name, Favorite::sql),
                    ImportPreviewDialog.skippedLines(read.skipped())).ifPresent(chosen -> {
                // Chi sostituisce tiene l'identificatore di prima, con la sua connessione e la descrizione.
                List<Favorite> next = chosen.stream().map(f -> current.stream()
                        .filter(o -> o.name().equalsIgnoreCase(f.name())).findFirst()
                        .map(o -> new Favorite(o.id(), o.name(), o.description(), f.sql(), o.connectionId()))
                        .orElse(f)).toList();
                if (!next.isEmpty()) {
                    FavoritesUi.putAll(app, next);
                }
                note(report, I18n.t("habits.imported.favorites", next.size()), read.skipped());
            });
        }, e -> Fx.error(I18n.t("habits.title"), e));
    }

    private static void note(TextArea report, String line, List<SnippetFiles.Skipped> skipped) {
        report.appendText(line + "\n");
        ImportPreviewDialog.skippedLines(skipped).forEach(s -> report.appendText(s + "\n"));
    }
}
