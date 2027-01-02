package deer.client.app;

import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.OneLine;
import deer.client.app.ui.OpenWindows;
import deer.client.history.QueryHistory;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.stage.Stage;
import javafx.util.Duration;

/** La cronologia delle query: filtro, e doppio clic per riportare la query nell'editor. */
final class HistoryDialog {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    /**
     * Caratteri di ogni query letti per l'elenco. Una query di un dump ne ha milioni: mille così occuperebbero
     * gigabyte, e la finestra si fermerebbe a misurarle. Il testo intero si legge quando si sceglie.
     */
    static final int SQL_SHOWN = 2_000;

    private HistoryDialog() {}

    static void show(AppContext app, Consumer<String> insert,
            java.util.function.BiConsumer<deer.client.core.ConnectionProfile, String> restore) {
        if (!app.historyOpened().isDone()) {
            // La cronologia si apre in background all'avvio: si riapre il dialogo quando è pronta.
            app.historyOpened().whenComplete((v, e) -> javafx.application.Platform.runLater(() -> show(app, insert, restore)));
            return;
        }
        QueryHistory history = app.history().orElse(null);
        if (history == null) {
            Fx.error(I18n.t("history.title"), app.historyProblem().map(HistoryProblem::text)
                    .orElse(I18n.t("history.unavailable")));
            return;
        }
        // L'inserimento va nella finestra principale da cui si è aperta: una per ognuna.
        if (OpenWindows.front(HistoryDialog.class, Fx.mainWindow())) {
            return;
        }
        TableView<QueryHistory.Entry> table = A11y.name(new TableView<>(), I18n.t("access.historyTable"));
        table.setPlaceholder(new deer.client.app.ui.EmptyState(deer.client.app.ui.Icon.HISTORY,
                I18n.t("history.emptyTitle"), I18n.t("history.emptyText")).compact());
        table.getColumns().add(col(I18n.t("history.when"), e -> TIME.format(e.executedAt()), 150));
        table.getColumns().add(col(I18n.t("history.connection"), QueryHistory.Entry::connectionName, 140));
        table.getColumns().add(col("SQL", e -> OneLine.of(e.sql(), OneLine.CELL), 520));
        table.getColumns().add(col("ms", e -> Long.toString(e.durationMillis()), 70));
        table.getColumns().add(col(I18n.t("history.result"), e -> e.success() ? "✓" : "✗ " + e.message(), 200));
        TextField filter = new TextField();
        filter.setPromptText(I18n.t("history.filter"));
        // La cronologia si legge fuori dal thread JavaFX, dopo una breve pausa nella scrittura.
        HistoryLoader<List<QueryHistory.Entry>> loader = new HistoryLoader<>(filter::getText,
                text -> history.recent(1000, text, SQL_SHOWN), app.background(), Fx::later,
                HistoryLoader.Pause.of(Duration.millis(250)),
                entries -> table.setItems(FXCollections.observableArrayList(entries)),
                e -> Fx.error(I18n.t("history.title"), e));
        filter.textProperty().addListener((o, a, b) -> loader.filterChanged());
        Stage stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(I18n.t("history.title"));
        OpenWindows.opened(stage, HistoryDialog.class, Fx.mainWindow());
        Runnable choose = () -> {
            QueryHistory.Entry chosen = table.getSelectionModel().getSelectedItem();
            if (chosen != null) {
                choose(app, chosen, stage, insert, loader);
            }
        };
        table.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                choose.run();
            }
        });
        // Invio fa come il doppio clic, Esc chiude.
        A11y.onEnter(table, choose);
        Button clear = Icons.with(new Button(I18n.t("history.clear")), Icon.TRASH);
        clear.setOnAction(e -> {
            if (Fx.confirm(I18n.t("history.clear"), I18n.t("history.clearConfirm"))) {
                clear(app, history, loader);
            }
        });
        Button undo = new Button(I18n.t("restore.action"));
        undo.disableProperty().bind(javafx.beans.binding.Bindings.size(
                table.getSelectionModel().getSelectedItems()).isNotEqualTo(1));
        undo.setOnAction(e -> {
            QueryHistory.Entry chosen = table.getSelectionModel().getSelectedItem();
            wholeSql(app, chosen, stage, (window, sql) -> deer.client.app.restore.RestoreDialog.fromHistory(app,
                    chosen.connectionId(), sql, chosen.executedAt(), (profile, script) -> {
                        window.close();
                        restore.accept(profile, script);
                    }), () -> {});
        });
        table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        Button export = new Button(I18n.t("exports.export"));
        export.disableProperty().bind(javafx.beans.binding.Bindings.isEmpty(
                table.getSelectionModel().getSelectedItems()));
        export.setOnAction(e -> deer.client.app.editor.QueryExports.saveHistory(app, stage, history,
                table.getSelectionModel().getSelectedItems()));
        Button load = new Button(I18n.t("exports.import"));
        load.setOnAction(e -> deer.client.app.editor.QueryExports.openHistory(app, stage, history, loader::load));
        HBox top = new HBox(8, filter, undo, export, load, clear);
        top.setPadding(new javafx.geometry.Insets(10));
        top.getStyleClass().add("pane-header");
        HBox.setHgrow(filter, Priority.ALWAYS);
        BorderPane pane = new BorderPane(table, top, null, null, null);
        Scene scene = new Scene(pane, 1100, 560);
        scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
        stage.setScene(scene);
        stage.setOnHidden(e -> loader.close());
        loader.load();
        stage.show();
    }

    /**
     * Riporta la voce nell'editor e chiude la finestra. Se intanto la finestra
     * si è chiusa, o l'ha già fatto un doppio clic di prima, non succede niente.
     */
    private static void choose(AppContext app, QueryHistory.Entry chosen, Stage window, Consumer<String> insert,
            HistoryLoader<?> loader) {
        java.lang.ref.WeakReference<HistoryLoader<?>> list = new java.lang.ref.WeakReference<>(loader);
        wholeSql(app, chosen, window, (stage, sql) -> {
            if (stage.isShowing()) {
                insert.accept(sql);
                stage.close();
            }
        }, () -> {
            HistoryLoader<?> open = list.get();
            if (open != null) {
                open.load();
            }
        });
    }

    /**
     * Il testo intero di una voce letta con {@link #SQL_SHOWN}: subito se ci
     * sta, altrimenti dalla cronologia, fuori dal thread JavaFX. La lettura
     * aspetta il suo turno e tiene {@code window} solo con un riferimento
     * debole: chiusa, non resta in memoria.
     *
     * @param gone che cosa fare se intanto la voce non c'è più
     */
    static <W> void wholeSql(AppContext app, QueryHistory.Entry entry, W window, BiConsumer<W, String> then,
            Runnable gone) {
        QueryHistory history = app.history().orElse(null);
        if (entry.sql().length() < SQL_SHOWN || history == null) {
            then.accept(window, entry.sql());
            return;
        }
        Fx.onWhileAlive(CompletableFuture.supplyAsync(() -> {
            try {
                return history.sql(entry.id());
            } catch (java.sql.SQLException ex) {
                throw new CompletionException(ex);
            }
        }, app.background()), window, (open, sql) -> sql.ifPresentOrElse(text -> then.accept(open, text), gone),
                (open, ex) -> Fx.error(I18n.t("history.title"), ex));
    }

    /**
     * Svuota e rilegge. Lo svuotamento aspetta il suo turno: intanto la finestra si può chiudere e
     * non deve restare in memoria. L'errore si mostra comunque.
     */
    private static void clear(AppContext app, QueryHistory history, HistoryLoader<?> loader) {
        java.lang.ref.WeakReference<HistoryLoader<?>> window = new java.lang.ref.WeakReference<>(loader);
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                history.clear();
            } catch (java.sql.SQLException ex) {
                throw new CompletionException(ex);
            }
        }, app.background()), done -> {
            HistoryLoader<?> open = window.get();
            if (open != null) {
                open.load();
            }
        }, ex -> Fx.error(I18n.t("history.title"), ex));
    }

    private static TableColumn<QueryHistory.Entry, String> col(String title,
            java.util.function.Function<QueryHistory.Entry, String> value, double width) {
        TableColumn<QueryHistory.Entry, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
