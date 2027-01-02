package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminWindows;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Button;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/** La sottogriglia di una collezione, o di una colonna composta appiattita; doppio clic apre ciò che è annidato. */
final class CompositeGrid {
    private CompositeGrid() {}

    static void show(String title, Object value, deer.client.core.ConnectionProfile profile) {
        CompositeText.Table data = CompositeText.table(value instanceof List<?> l ? l : List.of(value));
        TableView<Map<String, Object>> table = new TableView<>();
        A11y.name(table, title);
        for (String column : data.columns()) {
            TableColumn<Map<String, Object>, String> c = new TableColumn<>(column);
            c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().containsKey(column)
                    ? CompositeText.cell(cd.getValue().get(column)) : ""));
            c.setPrefWidth(140);
            table.getColumns().add(c);
        }
        table.getItems().setAll(data.rows());
        table.getSelectionModel().setCellSelectionEnabled(true);
        Runnable open = () -> {
            var cell = table.getFocusModel().getFocusedCell();
            if (cell.getRow() < 0 || cell.getColumn() < 0) {
                return;
            }
            Object nested = table.getItems().get(cell.getRow()).get(data.columns().get(cell.getColumn()));
            if (nested instanceof List || nested instanceof Map) {
                show(title + " · " + data.columns().get(cell.getColumn()), nested, profile);
            }
        };
        table.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                open.run();
            }
        });
        table.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                open.run();
            }
        });
        Button copy = new Button(I18n.t("grid.composite.copy"));
        copy.setOnAction(e -> {
            if (!deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
                return;
            }
            ClipboardContent content = new ClipboardContent();
            content.putString(CompositeText.delimited(data, '\t'));
            Clipboard.getSystemClipboard().setContent(content);
        });
        Button save = new Button(I18n.t("grid.composite.save"));
        save.setOnAction(e -> {
            if (!deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
                return;
            }
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
            File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, save.getScene().getWindow());
            if (file == null) {
                return;
            }
            var written = CompletableFuture.runAsync(() -> {
                try {
                    Files.writeString(file.toPath(), CompositeText.delimited(data, ','), StandardCharsets.UTF_8);
                } catch (IOException x) {
                    throw new java.io.UncheckedIOException(x);
                }
            });
            Fx.on(written, v -> { }, x -> Fx.error(title, x));
        });
        VBox root = new VBox(8, deer.client.app.admin.ProtectedRead.badge(() -> new deer.client.core.ConnectionProfile[] {profile}), table,
                new HBox(8, copy, save));
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new javafx.geometry.Insets(10));
        AdminWindows.open(title, root, 720, 420);
    }
}
