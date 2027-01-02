package deer.client.app.load;

import deer.client.analysis.codescan.CodeScanner;
import deer.client.analysis.codescan.ScanReport;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** «Query nel codice»: la cartella, le query trovate con il giudizio, il confronto e il passaggio all'editor. */
public final class CodeScanWindow {
    private final AppContext app;
    private final Consumer<String> open;
    private final TextField excluded = new TextField("**/node_modules/**, **/target/**, **/build/**");
    private final TextField included = new TextField();
    private final CheckBox binaries = new CheckBox(I18n.t("scan.binaries"));
    private final Button group = new Button(I18n.t("scan.group"));
    private Consumer<List<String>> analyze;
    private final ListView<CodeScanner.Query> list = new ListView<>();
    private final TextArea output = new TextArea();
    private final Button choose = new Button(I18n.t("scan.folder"));
    private final Button save = new Button(I18n.t("load.save"));
    private final Button compare = new Button(I18n.t("load.compare"));
    private final Button editor = new Button(I18n.t("scan.open"));
    private final Stage stage = new Stage();
    private CodeScanner.Result result;

    private CodeScanWindow(AppContext app, Consumer<String> open) {
        this.app = app;
        this.open = open;
    }

    /**
     * @param open apre una query in un editor, senza eseguirla
     * @param analyze legge i piani stimati di un gruppo di query sulla connessione scelta
     */
    public static void show(AppContext app, Consumer<String> open, Consumer<List<String>> analyze) {
        CodeScanWindow window = new CodeScanWindow(app, open);
        window.analyze = analyze;
        window.window();
    }

    private void window() {
        choose.setOnAction(e -> scan());
        save.setOnAction(e -> saveReport());
        compare.setOnAction(e -> compare());
        editor.setOnAction(e -> open.accept("-- " + list.getSelectionModel().getSelectedItem().file() + ":"
                + list.getSelectionModel().getSelectedItem().line() + "\n"
                + list.getSelectionModel().getSelectedItem().sql()));
        group.setOnAction(e -> analyze.accept(chosen().stream()
                .filter(q -> q.level() != CodeScanner.Level.INCOMPLETE && q.level() != CodeScanner.Level.INVALID)
                .map(CodeScanner.Query::sql).distinct().toList()));
        group.setDisable(true);
        list.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        save.setDisable(true);
        compare.setDisable(true);
        editor.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(CodeScanner.Query q, boolean empty) {
                super.updateItem(q, empty);
                setText(empty || q == null ? null : ScanReport.line(q));
            }
        });
        output.setEditable(false);
        A11y.name(excluded, I18n.t("scan.excluded"));
        A11y.name(included, I18n.t("scan.included"));
        A11y.name(list, I18n.t("scan.queries"));
        A11y.name(output, I18n.t("load.report"));
        VBox root = new VBox(8, new Label(I18n.t("scan.help")),
                new HBox(8, new Label(I18n.t("scan.included")), included,
                        new Label(I18n.t("scan.excluded")), excluded, binaries, choose), list,
                new HBox(8, editor, group, save, compare), output);
        HBox.setHgrow(excluded, Priority.ALWAYS);
        VBox.setVgrow(list, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 900, 700);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("scan.title"));
        stage.show();
    }

    /** Le selezionate, o tutte se non se n'è scelta più di una. */
    private List<CodeScanner.Query> chosen() {
        var selected = list.getSelectionModel().getSelectedItems();
        return selected.size() > 1 ? List.copyOf(selected) : List.copyOf(list.getItems());
    }

    private void scan() {
        File folder = FileDialogs.directory(FileDialogs.Kind.OTHER, new DirectoryChooser(), stage);
        if (folder == null) {
            return;
        }
        List<String> globs = Arrays.asList(excluded.getText().split(","));
        List<String> only = Arrays.asList(included.getText().split(","));
        boolean binary = binaries.isSelected();
        choose.setDisable(true);
        output.setText(I18n.t("load.running"));
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return CodeScanner.scan(folder.toPath(), only, globs, binary);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), found -> {
            choose.setDisable(false);
            result = found;
            list.getItems().setAll(found.queries());
            save.setDisable(false);
            group.setDisable(found.queries().isEmpty());
            compare.setDisable(false);
            output.setText(I18n.t("scan.found", found.queries().size(), found.skipped().size()) + "\n"
                    + String.join("\n", found.skipped()));
        }, e -> {
            choose.setDisable(false);
            output.setText(Fx.message(e));
        });
    }

    private void saveReport() {
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, new FileChooser(), stage);
        if (file == null) {
            return;
        }
        String text = ScanReport.save(result);
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file.toPath(), text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), v -> { }, e -> output.setText(Fx.message(e)));
    }

    private void compare() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, new FileChooser(), stage);
        if (file == null) {
            return;
        }
        CodeScanner.Result now = result;
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return ScanReport.compare(ScanReport.read(Files.readString(file.toPath())), now);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), lines -> output.setText(String.join("\n", lines)),
                e -> output.setText(Fx.message(e)));
    }
}
