package deer.client.app.editor;

import deer.client.app.ui.A11y;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.sqltools.editing.TemplateParameters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import javafx.scene.input.DragEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.fxmisc.richtext.CodeArea;

/**
 * La raccolta dei modelli per tipo di oggetto: quelli del motore, quelli SQL
 * comuni e quelli dell'utente, divisi per categoria, con ricerca. Si inseriscono
 * con Invio o trascinandoli nell'editor.
 */
final class TemplateLibrary {
    static final DataFormat FORMAT = new DataFormat("application/x-deerclient-template");
    private static final String NAME = "<name, identifier, new_object>";

    /** Un modello: il corpo è già scritto come lo vuole l'inserimento degli snippet. */
    record Entry(String category, String name, String body) {
        @Override
        public String toString() {
            return name;
        }
    }

    private TemplateLibrary() {}

    /** Accetta nell'editor un modello trascinato dalla raccolta. */
    static void acceptDrops(CodeArea code, EditorWriting writing) {
        code.addEventFilter(DragEvent.DRAG_OVER, e -> {
            if (e.getDragboard().hasContent(FORMAT) && code.isEditable()) {
                e.acceptTransferModes(TransferMode.COPY);
                e.consume();
            }
        });
        code.addEventFilter(DragEvent.DRAG_DROPPED, e -> {
            if (e.getDragboard().hasContent(FORMAT) && code.isEditable()) {
                int at = code.hit(e.getX(), e.getY()).getInsertionIndex();
                String body = (String) e.getDragboard().getContent(FORMAT);
                e.setDropCompleted(true);
                e.consume();
                // La finestra dei parametri non si apre dentro il trascinamento.
                javafx.application.Platform.runLater(() -> insert(code, writing, at, at, body));
            }
        });
    }

    private static void insert(CodeArea code, EditorWriting writing, int from, int to, String body) {
        String text = body;
        if (!TemplateParameters.find(text).isEmpty()) {
            var values = EditorGestures.askParameters(text);
            if (values.isEmpty()) {
                return;
            }
            values.get().replaceAll((name, value) -> value.replace("$", "$$"));
            text = TemplateParameters.fill(text, values.get());
        }
        writing.insertSnippet(from, to, text);
        code.requestFocus();
    }

    static void show(AppContext app, CodeArea code, EditorWriting writing, Optional<DatabasePlugin> plugin) {
        List<Entry> entries = builtIn(plugin);
        TextField search = A11y.name(new TextField(), I18n.t("gestures.library.search"));
        search.setPromptText(I18n.t("gestures.library.search"));
        TreeView<Entry> tree = A11y.name(new TreeView<>(), I18n.t("gestures.library"));
        tree.setShowRoot(false);
        TextArea preview = A11y.name(new TextArea(), I18n.t("gestures.library.preview"));
        preview.setEditable(false);
        preview.getStyleClass().add("mono");
        preview.setPrefRowCount(10);
        Runnable fill = () -> fill(tree, entries, search.getText());
        search.textProperty().addListener((o, a, b) -> fill.run());
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, item) -> preview.setText(
                item == null || item.getValue().body() == null ? "" : item.getValue().body().replace("$$", "$")));
        Runnable use = () -> {
            var item = tree.getSelectionModel().getSelectedItem();
            if (item != null && item.getValue().body() != null && code.isEditable()) {
                insert(code, writing, code.getSelection().getStart(), code.getSelection().getEnd(),
                        item.getValue().body());
            }
        };
        tree.setCellFactory(t -> {
            TreeCell<Entry> cell = new TreeCell<>() {
                @Override
                protected void updateItem(Entry entry, boolean empty) {
                    super.updateItem(entry, empty);
                    setText(empty || entry == null ? null : entry.name());
                }
            };
            cell.setOnDragDetected(e -> {
                Entry entry = cell.getItem();
                if (entry != null && entry.body() != null) {
                    ClipboardContent content = new ClipboardContent();
                    content.put(FORMAT, entry.body());
                    cell.startDragAndDrop(TransferMode.COPY).setContent(content);
                    e.consume();
                }
            });
            cell.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2) {
                    use.run();
                }
            });
            return cell;
        });
        tree.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                use.run();
            }
        });
        Button insert = new Button(I18n.t("gestures.library.insert"));
        insert.setOnAction(e -> use.run());
        VBox box = new VBox(8, search, tree, preview, insert);
        box.setPadding(new javafx.geometry.Insets(10));
        VBox.setVgrow(tree, Priority.ALWAYS);
        Stage stage = new Stage();
        stage.initOwner(Fx.owner());
        stage.setTitle(I18n.t("gestures.library"));
        stage.setScene(new Scene(box, 460, 560));
        stage.getScene().getStylesheets().addAll(Fx.owner().getScene().getStylesheets());
        HelpContext.tag(stage, HelpTopic.PARAMETERS);
        fill.run();
        stage.show();
        // I modelli dell'utente si leggono in sottofondo.
        Fx.on(app.templatesLoading(), templates -> {
            String mine = I18n.t("gestures.library.mine");
            templates.all().forEach(t -> entries.add(new Entry(mine, t.name(), t.text())));
            fill.run();
        }, e -> { });
    }

    private static void fill(TreeView<Entry> tree, List<Entry> entries, String filter) {
        String wanted = filter.strip().toLowerCase(Locale.ROOT);
        Map<String, TreeItem<Entry>> groups = new LinkedHashMap<>();
        for (Entry e : entries) {
            if ((e.category() + " " + e.name() + " " + e.body()).toLowerCase(Locale.ROOT).contains(wanted)) {
                groups.computeIfAbsent(e.category(), c -> {
                    TreeItem<Entry> group = new TreeItem<>(new Entry(c, c, null));
                    group.setExpanded(true);
                    return group;
                }).getChildren().add(new TreeItem<>(e));
            }
        }
        TreeItem<Entry> root = new TreeItem<>();
        root.getChildren().addAll(groups.values());
        tree.setRoot(root);
    }

    private static List<Entry> builtIn(Optional<DatabasePlugin> plugin) {
        List<Entry> out = new ArrayList<>();
        String tables = I18n.t("gestures.library.tables");
        out.add(new Entry(tables, "CREATE TABLE", "CREATE TABLE <table, identifier, new_table> (\n"
                + "    id INTEGER NOT NULL PRIMARY KEY,\n    <column, identifier, name> <type, type, VARCHAR(100)>\n);\n"));
        out.add(new Entry(tables, "ALTER TABLE ADD", "ALTER TABLE <table, identifier, my_table> ADD "
                + "<column, identifier, new_column> <type, type, VARCHAR(100)>;\n"));
        out.add(new Entry(I18n.t("gestures.library.views"), "CREATE VIEW", "CREATE VIEW <view, identifier, new_view> "
                + "AS\nSELECT *\nFROM <table, identifier, my_table>;\n"));
        out.add(new Entry(I18n.t("gestures.library.indexes"), "CREATE INDEX", "CREATE INDEX "
                + "<index, identifier, new_index> ON <table, identifier, my_table> (<column, identifier, id>);\n"));
        String queries = I18n.t("gestures.library.queries");
        out.add(new Entry(queries, "SELECT", "SELECT *\nFROM <table, identifier, my_table>\nWHERE "
                + "<column, identifier, id> = <value, number, 1>;\n"));
        out.add(new Entry(queries, "INSERT", "INSERT INTO <table, identifier, my_table> (<column, identifier, id>)\n"
                + "VALUES (<value, number, 1>);\n"));
        out.add(new Entry(queries, "UPDATE", "UPDATE <table, identifier, my_table>\nSET "
                + "<column, identifier, name> = <value, string, 'x'>\nWHERE <key, identifier, id> = <id, number, 1>;\n"));
        out.add(new Entry(queries, "DELETE", "DELETE FROM <table, identifier, my_table>\nWHERE "
                + "<column, identifier, id> = <value, number, 1>;\n"));
        plugin.ifPresent(p -> {
            for (MetaKind kind : List.of(MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.TRIGGER, MetaKind.PACKAGE,
                    MetaKind.TYPE)) {
                p.sourceTemplate(kind, null, "new_object", null).ifPresent(source -> {
                    String key = "code.kind." + kind.name();
                    String body = source.replace("$", "$$").replace("new_object", NAME);
                    out.add(new Entry(I18n.t("gestures.library.code"), I18n.t(key), body));
                });
            }
        });
        return out;
    }
}
