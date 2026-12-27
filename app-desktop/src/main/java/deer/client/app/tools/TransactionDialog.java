package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.AutoCommitSwitch;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.SessionManager;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.core.IsolationLevel;
import deer.client.engine.DatabaseSession;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La transazione di una connessione aperta: modalità (auto, manuale,
 * smart), livello di isolamento della sessione, istruzioni di modifica
 * eseguite dall'inizio della transazione aperta, commit e rollback. Si
 * aggiorna da sola ogni secondo. Con una connessione per editor le sessioni
 * dello stesso profilo sono più d'una: la finestra dice su quale agisce.
 */
public final class TransactionDialog {
    private TransactionDialog() {}

    /** Apre la finestra sulla sessione condivisa del profilo; la connessione si apre se non lo è già. */
    public static void show(AppContext app, ConnectionProfile profile) {
        show(app, profile, app.sessions().connect(profile));
    }

    /** Apre la finestra sulla sessione che l'editor usa: la sua, se ne ha una, o quella condivisa. */
    public static void show(AppContext app, ConnectionProfile profile, SessionManager.EditorOwner editor) {
        show(app, profile, app.sessions().connectEditor(editor, profile));
    }

    private static void show(AppContext app, ConnectionProfile profile, CompletableFuture<DatabaseSession> session) {
        Fx.on(session, s -> open(app, s), e -> Fx.error(I18n.t("tools.tx.title", profile.name()), e));
    }

    private static void open(AppContext app, DatabaseSession session) {
        if (OpenWindows.front(TransactionDialog.class, session)) {
            return;
        }
        String title = I18n.t("tools.tx.title", app.sessions().nameOf(session));
        Label which = new Label(app.sessions().editorTitle(session).map(t -> I18n.t("tools.tx.sessionEditor", t))
                .orElseGet(() -> I18n.t("tools.tx.sessionShared")));
        which.setId("tx-session");
        which.setWrapText(true);
        // L'elenco prende l'altezza che trova: senza un minimo la riga resta una e si taglia.
        which.setMinHeight(Region.USE_PREF_SIZE);
        Label state = new Label();
        state.getStyleClass().add("tool-status");
        ListView<String> log = A11y.name(new ListView<>(), I18n.t("access.transactionLog"));
        log.setPlaceholder(new Label(I18n.t("tools.tx.empty")));
        ComboBox<IsolationLevel> isolation = new ComboBox<>(FXCollections.observableArrayList(IsolationLevel.values()));
        isolation.setValue(session.isolation());
        Button apply = new Button(I18n.t("tools.tx.applyIsolation"));
        apply.setOnAction(e -> Fx.on(session.setIsolation(isolation.getValue()),
                x -> Fx.on(session.currentIsolation(), l -> state.setText(describe(session) + " · "
                        + I18n.t("tools.tx.isolationNow", l)), err -> { }),
                err -> Fx.error(title, err)));
        Button mode = new Button();
        mode.setId("tx-mode");
        Button commit = new Button("Commit");
        commit.setId("tx-commit");
        commit.setOnAction(e -> Fx.on(session.commit(), x -> { }, err -> Fx.error(title, err)));
        Button rollback = new Button("Rollback");
        rollback.setId("tx-rollback");
        rollback.setOnAction(e -> Fx.on(session.rollback(), x -> { }, err -> Fx.error(title, err)));
        Button copy = new Button(I18n.t("tools.tx.copy"));
        copy.setOnAction(e -> {
            var content = new javafx.scene.input.ClipboardContent();
            content.putString(copyText(session.transactionLog(), session.transactionLogOmitted()));
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
        });
        Label partial = new Label();
        partial.setId("tx-partial");
        partial.setWrapText(true);
        partial.setMinHeight(Region.USE_PREF_SIZE);
        partial.managedProperty().bind(partial.visibleProperty());
        Runnable refresh = () -> {
            state.setText(describe(session));
            log.getItems().setAll(session.transactionLog());
            int omitted = session.transactionLogOmitted();
            partial.setVisible(omitted > 0);
            partial.setText(omitted > 0 ? I18n.t("tools.tx.partial", omitted) : "");
            // Conta anche una transazione che ha solo letto: può tenere dei lock. Fallita, si annulla soltanto.
            DatabaseSession.TransactionState tx = session.transactionState();
            commit.setDisable(tx == DatabaseSession.TransactionState.NONE
                    || tx == DatabaseSession.TransactionState.FAILED);
            rollback.setDisable(tx == DatabaseSession.TransactionState.NONE);
            boolean auto = session.isAutoCommit();
            mode.setText(auto ? I18n.t("tools.tx.toManual") : I18n.t("tools.tx.toAuto"));
            // Ciò che il pulsante fa è ciò che dice, anche se intanto la modalità è cambiata altrove.
            mode.setUserData(!auto);
            mode.setDisable(session.isSmartCommit());
        };
        mode.setOnAction(e -> Fx.on(AutoCommitSwitch.change(app, session, (Boolean) mode.getUserData()),
                x -> refresh.run(), err -> {
                    refresh.run();
                    Fx.error(title, err);
                }));
        refresh.run();
        // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
        FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(1), refresh);
        timer.play();
        HBox isolationRow = new HBox(8, new Label(I18n.t("tools.tx.isolation")), isolation, apply);
        HBox buttons = new HBox(8, mode, commit, rollback, copy);
        VBox root = new VBox(10, which, state, isolationRow, new Label(I18n.t("tools.tx.log")), partial, log, buttons);
        VBox.setVgrow(log, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 640, 460);
        OpenWindows.opened(stage, TransactionDialog.class, session);
        java.util.function.Consumer<String> closed = id -> {
            if (id.equals(session.profile().id()) && !app.sessions().all().contains(session)) {
                stage.close();
            }
        };
        app.sessions().addListener(closed);
        // SessionManager vive quanto l'app: senza toglierlo terrebbe la finestra chiusa.
        stage.setOnHidden(e -> {
            timer.stop();
            app.sessions().removeListener(closed);
        });
    }

    /** Il testo di «Copia le istruzioni»; se le ultime mancano lo dice un commento in testa. */
    static String copyText(List<String> statements, int omitted) {
        return (omitted > 0 ? "-- " + I18n.t("tools.tx.partial", omitted) + "\n" : "")
                + (statements.isEmpty() ? "" : String.join(";\n", statements) + ";\n");
    }

    private static String describe(DatabaseSession s) {
        String mode = s.isSmartCommit() ? I18n.t("tools.tx.modeSmart") : s.isAutoCommit() ? I18n.t("tools.tx.modeAuto")
                : I18n.t("tools.tx.modeManual");
        String tx = switch (s.transactionState()) {
            case NONE -> I18n.t("tools.tx.none");
            case UNCHANGED -> I18n.t("tools.tx.unchanged");
            case CHANGED -> I18n.t("tools.tx.open", s.transactionLog().size() + s.transactionLogOmitted());
            case FAILED -> I18n.t("tools.tx.failed");
        };
        return mode + " · " + tx;
    }
}
