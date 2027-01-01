package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.ScriptFiles;
import deer.client.app.sqleditor.FormatFiles;
import deer.client.app.ui.A11y;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * La formattazione di più file o di una cartella: prima si vede, file per
 * file, com'è e come diventerebbe; si scrive solo con «Scrivi» e la conferma.
 */
public final class FormatFilesWindow {
    private final AppContext app;
    private final SqlFlavor flavor;
    private final ListView<FormatFiles.Change> changes =
            A11y.name(new ListView<>(), I18n.t("formatFiles.list"));
    private final TextArea before = area("formatFiles.before");
    private final TextArea after = area("formatFiles.after");
    private final Label status = new Label(I18n.t("formatFiles.choose"));
    private final Button write = new Button(I18n.t("formatFiles.write"));
    private Stage stage;

    private FormatFilesWindow(AppContext app, SqlFlavor flavor) {
        this.app = app;
        this.flavor = flavor;
    }

    /**
     * Apre la finestra.
     *
     * @param flavor il dialetto dei file che l'estensione non dice essere procedurali
     */
    public static FormatFilesWindow show(AppContext app, SqlFlavor flavor) {
        FormatFilesWindow w = new FormatFilesWindow(app, flavor);
        w.build();
        return w;
    }

    private static TextArea area(String key) {
        TextArea a = A11y.name(new TextArea(), I18n.t(key));
        a.setEditable(false);
        a.getStyleClass().add("output");
        return a;
    }

    private void build() {
        Button files = new Button(I18n.t("formatFiles.files"));
        files.setOnAction(e -> {
            List<File> chosen = FileDialogs.openMany(FileDialogs.Kind.SCRIPT, new FileChooser(), stage);
            if (chosen != null && !chosen.isEmpty()) {
                scan(chosen.stream().map(File::toPath).toList());
            }
        });
        Button folder = new Button(I18n.t("formatFiles.folder"));
        folder.setOnAction(e -> {
            File chosen = FileDialogs.directory(FileDialogs.Kind.SCRIPT, new DirectoryChooser(), stage);
            if (chosen != null) {
                scan(List.of(chosen.toPath()));
            }
        });
        write.setDisable(true);
        write.setOnAction(e -> write());
        Button close = new Button(I18n.t("formatFiles.close"));
        close.setCancelButton(true);
        close.setOnAction(e -> stage.close());
        changes.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(FormatFiles.Change c, boolean empty) {
                super.updateItem(c, empty);
                setText(empty || c == null ? null : c.file().getFileName() + (c.problems().isEmpty() ? ""
                        : "  ⚠ " + FormatFiles.describe(c.problems().getFirst())));
            }
        });
        changes.getSelectionModel().selectedItemProperty().addListener((o, a, c) -> {
            before.setText(c == null ? "" : c.before());
            after.setText(c == null ? "" : c.after());
        });
        VBox left = labelled("formatFiles.before", before);
        VBox right = labelled("formatFiles.after", after);
        SplitPane diff = new SplitPane(changes, left, right);
        diff.setDividerPositions(0.24, 0.62);
        HBox top = new HBox(8, files, folder);
        top.setPadding(new Insets(8));
        status.setWrapText(true);
        HBox.setHgrow(status, Priority.ALWAYS);
        status.setMaxWidth(Double.MAX_VALUE);
        HBox bottom = new HBox(8, status, write, close);
        bottom.setPadding(new Insets(8));
        stage = WritingWindows.open(I18n.t("formatFiles.title"), new BorderPane(diff, top, null, bottom, null),
                940, 600);
    }

    private static VBox labelled(String key, TextArea area) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(area);
        VBox.setVgrow(area, Priority.ALWAYS);
        return new VBox(4, label, area);
    }

    /** Legge i file e mostra quelli che cambierebbero o che non si possono formattare. */
    void scan(List<Path> paths) {
        var options = app.settings().format().options();
        write.setDisable(true);
        changes.getItems().clear();
        status.setText(I18n.t("formatFiles.reading"));
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
            List<FormatFiles.Change> found = new ArrayList<>();
            for (Path file : FormatFiles.expand(paths)) {
                found.add(FormatFiles.check(file, null, flavor, options));
            }
            return found;
        }), found -> {
            changes.getItems().setAll(found.stream().filter(c -> c.changed() || !c.problems().isEmpty()).toList());
            changes.getSelectionModel().selectFirst();
            long toWrite = found.stream().filter(FormatFiles.Change::changed).count();
            write.setDisable(toWrite == 0);
            status.setText(I18n.t("formatFiles.summary", toWrite, found.size()));
        }, e -> status.setText(Fx.message(e)));
    }

    private void write() {
        List<FormatFiles.Change> chosen = changes.getItems().stream().filter(FormatFiles.Change::changed).toList();
        if (!Fx.confirm(I18n.t("formatFiles.title"), I18n.t("formatFiles.confirm", chosen.size()))) {
            return;
        }
        write.setDisable(true);
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
            int written = 0;
            for (FormatFiles.Change c : chosen) {
                if (FormatFiles.write(c)) {
                    written++;
                }
            }
            return written;
        }), written -> {
            changes.getItems().clear();
            status.setText(I18n.t("formatFiles.written", written, chosen.size() - written));
        }, e -> status.setText(Fx.message(e)));
    }

    /** Per le prove: i file in anteprima. */
    List<FormatFiles.Change> preview() {
        return changes.getItems();
    }

    Stage stage() {
        return stage;
    }
}
