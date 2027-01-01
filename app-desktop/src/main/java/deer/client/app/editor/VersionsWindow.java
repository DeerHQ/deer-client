package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.TextVersions;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.core.ConnectionProfile;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;

/** «Versioni precedenti…»: elenco, ricerca, confronto, ripristino, limiti ed esclusioni. */
final class VersionsWindow {
    private final AppContext app;
    private final SqlEditorTab tab;
    private final TextField search = new TextField();
    private final CheckBox onlyThis = new CheckBox(I18n.t("versions.onlyThis"));
    private final ListView<TextVersions.Version> list = new ListView<>();
    private final CodeArea preview = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()),
            I18n.t("versions.preview"));
    private Stage stage;

    private VersionsWindow(AppContext app, SqlEditorTab tab) {
        this.app = app;
        this.tab = tab;
    }

    static void show(AppContext app, SqlEditorTab tab) {
        new VersionsWindow(app, tab).open();
    }

    private void open() {
        DateTimeFormatter when = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.MEDIUM)
                .withZone(ZoneId.systemDefault());
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(TextVersions.Version item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : when.format(item.at()) + " · " + item.title() + " · "
                        + connectionName(item.connectionId())
                        + (item.schema().isEmpty() ? "" : " · " + item.schema()));
            }
        });
        A11y.name(list, I18n.t("versions.list"));
        preview.setEditable(false);
        preview.getStyleClass().add("sql-editor");
        search.setPromptText(I18n.t("versions.search"));
        A11y.name(search, I18n.t("versions.search"));
        onlyThis.setSelected(true);
        search.textProperty().addListener((o, a, b) -> refresh());
        onlyThis.selectedProperty().addListener((o, a, b) -> refresh());
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) ->
                preview.replaceText(b == null ? "" : b.text()));

        Button compare = button("versions.compare", v -> ScriptDiffWindow.show(tab,
                new ScriptDiffWindow.Source(when.format(v.at()), () -> CompletableFuture.completedFuture(v.text()))));
        Button restore = button("versions.restore", v -> tab.restoreText(v.text(), false));
        Button insert = button("versions.insert", v -> {
            if (!preview.getSelectedText().isEmpty()) {
                tab.restoreText(preview.getSelectedText(), true);
            }
        });

        SplitPane split = new SplitPane(list, new VirtualizedScrollPane<>(preview));
        split.setDividerPositions(0.4);
        HBox top = row(search, onlyThis);
        VBox bottom = new VBox(row(compare, restore, insert), options());
        BorderPane root = new BorderPane(split, top, null, bottom, null);
        stage = WritingWindows.open(I18n.t("versions.title", tab.editorTitle()), root, 1000, 650);
        refresh();
    }

    /** La riga dei limiti, delle esclusioni e della cancellazione. */
    private HBox options() {
        TextVersions versions = app.textVersions();
        Spinner<Integer> days = new Spinner<>(1, 3650, 30);
        Spinner<Integer> megabytes = new Spinner<>(1, 500, 20);
        CheckBox noTab = new CheckBox(I18n.t("versions.excludeTab"));
        CheckBox noConnection = new CheckBox(I18n.t("versions.excludeConnection"));
        String connection = tab.profile().map(ConnectionProfile::id).orElse("");
        noConnection.setDisable(connection.isEmpty());
        Label daysLabel = new Label(I18n.t("versions.days"));
        daysLabel.setLabelFor(days);
        Label sizeLabel = new Label(I18n.t("versions.megabytes"));
        sizeLabel.setLabelFor(megabytes);
        Button clear = new Button(I18n.t("versions.clear"));
        clear.setOnAction(e -> {
            if (Fx.confirm(I18n.t("versions.clear"), I18n.t("versions.clearConfirm"))) {
                versions.clear();
                refresh();
            }
        });
        // I controlli si collegano dopo aver ricevuto i valori salvati: mostrarli non li riscrive.
        Fx.on(versions.options(), o -> {
            days.getValueFactory().setValue(o.days());
            megabytes.getValueFactory().setValue(o.megabytes());
            noTab.setSelected(o.excludedEditors().contains(tab.versionId()));
            noConnection.setSelected(o.excludedConnections().contains(connection));
            Runnable limits = () -> {
                versions.limits(days.getValue(), megabytes.getValue());
                refresh();
            };
            days.valueProperty().addListener((p, a, b) -> limits.run());
            megabytes.valueProperty().addListener((p, a, b) -> limits.run());
            noTab.setOnAction(e -> {
                versions.excludeEditor(tab.versionId(), noTab.isSelected());
                refresh();
            });
            noConnection.setOnAction(e -> {
                versions.excludeConnection(connection, noConnection.isSelected());
                refresh();
            });
        }, e -> { });
        return row(daysLabel, days, sizeLabel, megabytes, noTab, noConnection, clear);
    }

    private static HBox row(javafx.scene.Node... nodes) {
        HBox box = new HBox(8, nodes);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(6));
        return box;
    }

    private Button button(String key, java.util.function.Consumer<TextVersions.Version> action) {
        Button b = new Button(I18n.t(key));
        b.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        b.setOnAction(e -> action.accept(list.getSelectionModel().getSelectedItem()));
        return b;
    }

    private String connectionName(String id) {
        return id.isEmpty() ? "—" : app.connections().byId(id).map(ConnectionProfile::name).orElse("—");
    }

    private void refresh() {
        String query = search.getText();
        CompletableFuture<List<TextVersions.Version>> found =
                app.textVersions().find(onlyThis.isSelected() ? tab.versionId() : null, query);
        Fx.on(found, versions -> {
            // Una ricerca superata da un'altra non si mostra.
            if (query.equals(search.getText())) {
                list.getItems().setAll(versions);
            }
        }, e -> { });
    }
}
