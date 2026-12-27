package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.ToolBar;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

/**
 * Le transazioni in sospeso su tutte le connessioni aperte: per ognuna si
 * può fare commit o rollback senza cercare l'editor che l'ha aperta. Ci sono
 * anche quelle senza modifiche, che possono bloccare altri utenti.
 */
public final class PendingTransactionsDialog {
    private final AppContext app;
    private final Runnable changed;
    private final TableView<DatabaseSession> table = A11y.name(new TableView<>(), I18n.t("access.pendingTable"));
    private final Label summary = new Label();

    private PendingTransactionsDialog(AppContext app, Runnable changed) {
        this.app = app;
        this.changed = changed;
    }

    /**
     * Le sessioni aperte con una transazione in sospeso, nell'ordine delle
     * connessioni: per ogni profilo prima la connessione condivisa, poi
     * quelle degli editor che ne hanno una loro.
     */
    public static List<DatabaseSession> pending(AppContext app) {
        List<DatabaseSession> out = new ArrayList<>();
        List<DatabaseSession> all = app.sessions().all();
        for (ConnectionProfile p : app.connections().all()) {
            for (DatabaseSession s : all) {
                if (s.profile().id().equals(p.id()) && s.hasOpenTransaction()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    /**
     * Apre la finestra, o porta davanti quella già aperta con l'elenco di adesso.
     *
     * @param changed chiamato dopo ogni commit o rollback, per aggiornare il resto dell'interfaccia
     */
    public static void show(AppContext app, Runnable changed) {
        OpenWindows.find(PendingTransactionsDialog.class).ifPresentOrElse(PendingTransactionsDialog::reload,
                () -> new PendingTransactionsDialog(app, changed).open());
    }

    private void open() {
        table.getColumns().add(text(I18n.t("pending.connection"), app.sessions()::nameOf, 220));
        table.getColumns().add(text(I18n.t("pending.environment"), s -> String.valueOf(s.profile().environment()),
                90));
        table.getColumns().add(text(I18n.t("pending.mode"), s -> s.isAutoCommit() ? "auto-commit"
                : I18n.t("pending.manual"), 110));
        table.getColumns().add(text(I18n.t("pending.state"), PendingTransactionsDialog::state, 200));
        TableColumn<DatabaseSession, DatabaseSession> actions = new TableColumn<>("");
        actions.setCellValueFactory(c -> new javafx.beans.property.ReadOnlyObjectWrapper<>(c.getValue()));
        actions.setCellFactory(c -> new ActionsCell());
        actions.setPrefWidth(260);
        actions.setMinWidth(260);
        actions.setSortable(false);
        table.getColumns().add(actions);
        deer.client.app.ui.TableHeaders.keepWhole(table);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        Label empty = new Label(I18n.t("pending.none"));
        empty.getStyleClass().add("nav-message");
        table.setPlaceholder(empty);
        Button refresh = Icons.with(new Button(I18n.t("pending.refresh")), Icon.REFRESH);
        refresh.setOnAction(e -> reload());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        ToolBar bar = new ToolBar(summary, spacer, refresh);
        BorderPane root = new BorderPane(table);
        root.setTop(bar);
        root.getStyleClass().add("pending-window");
        Stage stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(I18n.t("pending.title"));
        OpenWindows.opened(stage, this);
        stage.setScene(new Scene(root, 940, 320));
        stage.getScene().addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                stage.close();
            }
        });
        reload();
        stage.show();
    }

    private void reload() {
        List<DatabaseSession> list = pending(app);
        table.setItems(FXCollections.observableArrayList(list));
        summary.setText(I18n.t("pending.count", list.size()));
    }

    /**
     * Commit o rollback di una connessione intera, dopo la conferma che ne dice il nome: può
     * toccare anche modifiche fatte da altre schede. Se la sessione è occupata il lavoro si
     * mette in coda, e il thread dell'interfaccia non aspetta.
     *
     * @return il lavoro partito, vuoto se l'utente ha annullato
     */
    public static Optional<CompletableFuture<Void>> finish(AppContext app, DatabaseSession s, boolean commit) {
        String what = commit ? "COMMIT" : "ROLLBACK";
        if (!Fx.confirm(I18n.t("pending.title"), I18n.t("pending.confirm", what, app.sessions().nameOf(s)))) {
            return Optional.empty();
        }
        return Optional.of(commit ? s.commit() : s.rollback());
    }

    private void finish(DatabaseSession s, boolean commit) {
        finish(app, s, commit).ifPresent(f -> Fx.on(f, v -> {
            reload();
            changed.run();
        }, e -> {
            // Un commit rifiutato può aver chiuso lo stesso la transazione: l'elenco si rilegge.
            reload();
            changed.run();
            Fx.error(I18n.t("tx.error"), e);
        }));
    }

    private static String state(DatabaseSession s) {
        return switch (s.transactionState()) {
            case NONE -> "";
            case UNCHANGED -> I18n.t("pending.state.unchanged");
            case CHANGED -> I18n.t("pending.state.changed");
            case FAILED -> I18n.t("pending.state.failed");
        };
    }

    private static TableColumn<DatabaseSession, String> text(String title,
            java.util.function.Function<DatabaseSession, String> value, double width) {
        TableColumn<DatabaseSession, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        c.setPrefWidth(width);
        return c;
    }

    private final class ActionsCell extends TableCell<DatabaseSession, DatabaseSession> {
        private final Button commit = Icons.with(new Button("Commit"), Icon.COMMIT);
        private final Button rollback = Icons.with(new Button("Rollback"), Icon.ROLLBACK);
        private final HBox box = new HBox(6, commit, rollback);

        {
            commit.setMinWidth(Region.USE_PREF_SIZE);
            rollback.setMinWidth(Region.USE_PREF_SIZE);
        }

        @Override
        protected void updateItem(DatabaseSession s, boolean empty) {
            super.updateItem(s, empty);
            if (empty || s == null) {
                setGraphic(null);
                return;
            }
            commit.setOnAction(e -> finish(s, true));
            rollback.setOnAction(e -> finish(s, false));
            commit.setDisable(s.transactionState() == DatabaseSession.TransactionState.FAILED);
            setGraphic(box);
        }
    }
}
