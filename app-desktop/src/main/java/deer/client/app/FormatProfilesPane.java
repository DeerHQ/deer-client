package deer.client.app;

import deer.client.app.shell.ScriptFiles;
import deer.client.app.ui.A11y;
import deer.client.sqltools.FormatOptions;
import deer.client.sqltools.FormatProfile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;

/** I profili di formattazione con nome, e il salvataggio nella cartella del progetto. */
final class FormatProfilesPane {
    private static final String SUFFIX = ".properties";

    private final Path folder;
    private final ComboBox<String> names = new ComboBox<>();
    private final Label status = new Label();
    private final VBox node;

    FormatProfilesPane(AppContext app, Supplier<FormatOptions> chosen, Consumer<FormatOptions> load) {
        folder = app.platform().directories().config().resolve("format-profiles");
        A11y.name(names, I18n.t("prefs.formatProfile"));
        names.setPrefWidth(200);
        names.setOnAction(e -> {
            String name = names.getValue();
            if (name != null) {
                run(() -> FormatProfile.read(Files.readString(file(name), StandardCharsets.UTF_8)), load);
            }
        });
        Button save = new Button(I18n.t("prefs.formatProfileSave"));
        save.setOnAction(e -> {
            TextInputDialog ask = new TextInputDialog(names.getValue() == null ? "" : names.getValue());
            ask.setTitle(I18n.t("prefs.formatProfile"));
            ask.setHeaderText(null);
            ask.setContentText(I18n.t("prefs.formatProfileName"));
            ask.initOwner(names.getScene().getWindow());
            // Il nome diventa un nome di file: solo lettere, cifre, spazi, trattini.
            String name = ask.showAndWait().orElse("").replaceAll("[^\\p{L}\\p{N} _-]", "").strip();
            if (!name.isEmpty()) {
                String text = FormatProfile.write(chosen.get());
                run(() -> {
                    Files.createDirectories(folder);
                    Files.writeString(file(name), text);
                    return list();
                }, all -> names.getItems().setAll(all));
            }
        });
        Button delete = new Button(I18n.t("prefs.formatProfileDelete"));
        delete.disableProperty().bind(names.valueProperty().isNull());
        delete.setOnAction(e -> {
            String name = names.getValue();
            if (Fx.confirm(I18n.t("prefs.formatProfile"), I18n.t("prefs.formatProfileDeleteConfirm", name))) {
                run(() -> {
                    Files.deleteIfExists(file(name));
                    return list();
                }, all -> {
                    names.setValue(null);
                    names.getItems().setAll(all);
                });
            }
        });
        Button project = new Button(I18n.t("prefs.formatProjectSave"));
        project.setOnAction(e -> {
            Path target = app.scriptsFolder().resolve(FormatProfile.FILE_NAME);
            String text = FormatProfile.write(chosen.get());
            run(() -> Files.exists(target), exists -> {
                if (!exists || Fx.confirm(I18n.t("prefs.formatProfile"),
                        I18n.t("prefs.formatProjectReplace", target))) {
                    run(() -> {
                        Files.createDirectories(target.getParent());
                        return Files.writeString(target, text);
                    }, written -> status.setText(I18n.t("prefs.formatProjectSaved", written)));
                }
            });
        });
        status.setWrapText(true);
        status.setMaxWidth(440);
        node = new VBox(6, new FlowPane(6, 6, names, save, delete, project), status);
        run(this::list, all -> names.getItems().setAll(all));
    }

    VBox node() {
        return node;
    }

    private Path file(String name) {
        return folder.resolve(name + SUFFIX);
    }

    private List<String> list() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(SUFFIX))
                    .map(n -> n.substring(0, n.length() - SUFFIX.length())).sorted().toList();
        }
    }

    private <T> void run(java.util.concurrent.Callable<T> work, Consumer<T> then) {
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, work), then, e -> status.setText(Fx.message(e)));
    }
}
