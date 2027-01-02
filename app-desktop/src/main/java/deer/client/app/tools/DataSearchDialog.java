package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.engine.DataSearch;
import deer.client.engine.DatabaseSession;
import java.util.function.BiConsumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Cerca un testo in tutte le colonne di tutte le tabelle di uno
 * schema: un limite di righe per tabella, annullabile, risultati per
 * tabella; un doppio clic apre la query che trova le righe.
 */
public final class DataSearchDialog {
    private DataSearchDialog() {}

    /**
     * Apre la finestra.
     *
     * @param selected l'oggetto scelto nel navigator: la ricerca parte dal suo schema; può essere {@code null}
     * @param openEditor apre un editor SQL con la query data; {@code null} per copiarla negli appunti
     */
    public static void show(AppContext app, ConnectionProfile profile, MetaNode selected,
            BiConsumer<ConnectionProfile, String> openEditor) {
        String title = I18n.t("tools.search.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> open(app, s, title, selected, openEditor), e -> Fx.error(title, e));
    }

    private static void open(AppContext app, DatabaseSession session, String title, MetaNode selected,
            BiConsumer<ConnectionProfile, String> openEditor) {
        if (OpenWindows.front(DataSearchDialog.class, session)) {
            return;
        }
        ComboBox<MetaNode> container = Containers.combo();
        Fx.on(Containers.of(app.sessions().metadataCache(session.profile().id()), session), list -> {
            container.getItems().setAll(list);
            container.getSelectionModel().select(Containers.indexFor(list, selected));
        }, err -> Fx.error(title, err));
        TextField text = new TextField();
        text.setPromptText(I18n.t("tools.search.hint"));
        HBox.setHgrow(text, Priority.ALWAYS);
        Spinner<Integer> limit = new Spinner<>(1, 100_000, 100);
        limit.setEditable(true);
        limit.setPrefWidth(100);
        TableView<DataSearch.Hit> results = A11y.name(new TableView<>(), I18n.t("access.dataSearchResults"));
        results.setPlaceholder(new Label(I18n.t("tools.search.none")));
        TableColumn<DataSearch.Hit, String> table = new TableColumn<>(I18n.t("tools.search.table"));
        table.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().table().qualifiedName()));
        TableColumn<DataSearch.Hit, String> rows = new TableColumn<>(I18n.t("tools.search.rows"));
        rows.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().error().isEmpty()
                ? c.getValue().rows() + (c.getValue().more() ? "+" : "") : errorText(c.getValue())));
        results.getColumns().add(table);
        results.getColumns().add(rows);
        results.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        Label status = new Label();
        status.getStyleClass().add("tool-status");
        Button search = new Button(I18n.t("tools.search.run"));
        search.setDefaultButton(true);
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        Button openQuery = new Button(openEditor == null ? I18n.t("tools.search.copy") : I18n.t("tools.search.open"));
        openQuery.disableProperty().bind(results.getSelectionModel().selectedItemProperty().isNull());
        Runnable openSelected = () -> {
            DataSearch.Hit hit = results.getSelectionModel().getSelectedItem();
            if (hit == null || hit.query().isEmpty()) {
                return;
            }
            if (openEditor != null) {
                openEditor.accept(session.profile(), hit.query());
            } else {
                ClipboardContent c = new ClipboardContent();
                c.putString(hit.query());
                Clipboard.getSystemClipboard().setContent(c);
                status.setText(I18n.t("tools.search.copied"));
            }
        };
        openQuery.setOnAction(e -> openSelected.run());
        results.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openSelected.run();
            }
        });
        A11y.onEnter(results, openSelected);
        HBox top = new HBox(8, new Label(I18n.t("tools.container")), container, text,
                new Label(I18n.t("tools.search.limit")), limit, search, cancel);
        VBox root = new VBox(10, deer.client.app.admin.ProtectedRead.badge(() -> new deer.client.core.ConnectionProfile[] {session.profile()}),
                top, results, new HBox(8, openQuery), status);
        VBox.setVgrow(results, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 860, 520);
        OpenWindows.opened(stage, DataSearchDialog.class, session);
        search.setOnAction(e -> {
            MetaNode c = container.getValue();
            if (c == null || text.getText().isBlank()) {
                return;
            }
            DataSearch job = new DataSearch(session);
            results.getItems().clear();
            search.setDisable(true);
            cancel.setDisable(false);
            cancel.setOnAction(x -> job.cancel());
            status.setText(I18n.t("tools.search.running"));
            Fx.on(job.run(c.catalog(), c.schema(), text.getText(), limit.getValue(),
                    hit -> Fx.later(() -> results.getItems().add(hit))), hits -> {
                        search.setDisable(false);
                        cancel.setDisable(true);
                        long skipped = hits.stream().filter(h -> !h.error().isEmpty()).count();
                        status.setText(skipped == 0 ? I18n.t("tools.search.done", hits.size())
                                : I18n.t("tools.search.partial", hits.size() - skipped, skipped));
                    }, err -> {
                        search.setDisable(false);
                        cancel.setDisable(true);
                        status.setText("");
                        Fx.error(title, err);
                    });
        });
        stage.setOnHidden(e -> cancel.fire());
    }

    /** L'errore di una tabella: nella lingua dell'interfaccia se è del client, com'è se è del database. */
    private static String errorText(DataSearch.Hit hit) {
        return hit.reason() == null ? hit.error() : ExplanationTexts.text(hit.reason());
    }
}
