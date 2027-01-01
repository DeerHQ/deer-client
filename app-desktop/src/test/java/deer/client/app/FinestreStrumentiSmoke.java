package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.button;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.automation.SchedulerWindow;
import deer.client.app.insight.DashboardWindow;
import deer.client.app.shell.PendingTransactionsDialog;
import deer.client.app.tools.DataCompareDialog;
import deer.client.app.tools.MockDataDialog;
import deer.client.app.tools.SchemaDocDialog;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Spinner;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * Le finestre degli strumenti: si aprono centrate sulla finestra da cui
 * partono, dentro lo schermo; chieste di nuovo tornano davanti invece di
 * raddoppiare; le loro conferme compaiono su di loro; «Dashboard personali»
 * chiede prima di chiudersi solo dopo una modifica.
 */
final class FinestreStrumentiSmoke {
    private static final String TABLE = "finestre_strumenti";

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ProvaFile prova;
    private final Stage main;

    FinestreStrumentiSmoke(AppContext app, ConnectionProfile profile, ProvaFile prova) {
        this.app = app;
        this.profile = profile;
        this.prova = prova;
        this.main = (Stage) Fx.mainWindow();
    }

    void steps() throws Exception {
        Rectangle2D before = fx(() -> new Rectangle2D(main.getX(), main.getY(), main.getWidth(), main.getHeight()));
        place(new Rectangle2D(20, 30, 900, 620));
        opens(I18n.t("sched.title"), () -> SchedulerWindow.show(app));
        opens(I18n.t("deadlock.title"), () -> deer.client.app.tools.DeadlockWindow.show(app, null));
        opens(I18n.t("doc.title", profile.name()), () -> SchemaDocDialog.show(app, profile, null));
        opens(I18n.t("routinetest.title", profile.name()),
                () -> deer.client.app.routinetest.RoutineTestWindow.show(app, profile, null));
        opens(I18n.t("mock.title", profile.name()), () -> MockDataDialog.show(app, profile));
        // Nell'angolo in basso a destra: centrata sull'app uscirebbe dallo schermo.
        place(new Rectangle2D(690, 370, 900, 620));
        opens(I18n.t("datasets.title"),
                () -> deer.client.app.tools.TableSetCompareWindow.show(app, profile, (p, sql) -> { }));
        opens(I18n.t("linkedmock.title"), () -> deer.client.app.tools.LinkedMockWindow.show(app, profile));
        opens(I18n.t("datacompare.title"), () -> DataCompareDialog.show(app, profile, (p, sql) -> { }));
        opens(I18n.t("dash.title"), () -> DashboardWindow.show(app, profile));
        place(before);
        dashboard();
        pending();
        waiting();
    }

    /** Un errore arrivato mentre si aspetta un lavoro resta quando l'attesa si chiude da sola. */
    private void waiting() throws Exception {
        CompletableFuture<Void> work = new CompletableFuture<>();
        Platform.runLater(() -> Fx.waitOrLeave(work, Fx.owner(), "attesa", "un lavoro lento"));
        Stage wait = awaitWindow("attesa");
        prova.check(fx(() -> Fx.owner() == main), "gli avvisi compaiono su una finestra che si chiude da sola");
        Platform.runLater(() -> Fx.error("intanto", new IllegalStateException("un altro lavoro")));
        Stage error = awaitWindow("intanto");
        work.complete(null);
        prova.check(await(() -> fx(() -> !wait.isShowing())), "l'attesa non si chiude alla fine del lavoro");
        ProvaFile.sleep(0.3);
        prova.check(fx(error::isShowing), "l'errore è sparito con l'attesa");
        fx(() -> {
            error.close();
            return null;
        });
    }

    private void place(Rectangle2D at) throws Exception {
        fx(() -> {
            main.setX(at.getMinX());
            main.setY(at.getMinY());
            main.setWidth(at.getWidth());
            main.setHeight(at.getHeight());
            main.requestFocus();
            return null;
        });
        // Un gestore di finestre risponde anche con la posizione di prima: si guarda quando ha finito.
        ProvaFile.sleep(0.5);
        prova.check(await(() -> fx(() -> Math.abs(main.getX() - at.getMinX()) < 2
                && Math.abs(main.getWidth() - at.getWidth()) < 2)), "la finestra principale non si sposta");
    }

    private static List<Stage> titled(String title) {
        return Window.getWindows().stream().filter(Stage.class::isInstance).map(Stage.class::cast)
                .filter(s -> title.equals(s.getTitle())).toList();
    }

    private static void closeRequest(Stage window) {
        window.fireEvent(new WindowEvent(window, WindowEvent.WINDOW_CLOSE_REQUEST));
        if (window.isShowing()) {
            window.close();
        }
    }

    /** Si apre dove si lavora, e la seconda volta è la stessa. */
    private void opens(String title, Runnable show) throws Exception {
        Platform.runLater(show);
        Stage window = awaitWindow(title);
        ProvaFile.sleep(0.3);
        fx(() -> {
            Rectangle2D screen = Screen.getPrimary().getVisualBounds();
            double x = inside(main.getX() + (main.getWidth() - window.getWidth()) / 2, window.getWidth(), screen.getWidth());
            double y = inside(main.getY() + (main.getHeight() - window.getHeight()) / 2, window.getHeight(),
                    screen.getHeight());
            prova.check(Math.abs(window.getX() - x) < 3 && Math.abs(window.getY() - y) < 3, String.format(Locale.ROOT,
                    "«%s» si apre a %.0f,%.0f e non a %.0f,%.0f", title, window.getX(), window.getY(), x, y));
            prova.check(window.getOwner() == main, "«" + title + "» non è figlia della finestra principale");
            main.requestFocus();
            return null;
        });
        Platform.runLater(show);
        ProvaFile.sleep(0.5);
        prova.check(fx(() -> titled(title).equals(List.of(window))),
                "«" + title + "» chiesta due volte: " + fx(() -> titled(title).size()) + " finestre");
        prova.check(fx(() -> Fx.owner() == window), "«" + title + "» chiesta di nuovo non torna davanti");
        fx(() -> {
            window.close();
            return null;
        });
        prova.check(fx(() -> Fx.owner() == main), "chiusa «" + title + "», non si torna alla finestra principale");
    }

    private static double inside(double at, double length, double max) {
        return Math.max(0, Math.min(at, max - length));
    }

    private void dashboard() throws Exception {
        String title = I18n.t("dash.title");
        fx(() -> DashboardWindow.show(app, profile));
        Stage window = awaitWindow(title);
        Spinner<Integer> columns = columns(window);
        prova.check(await(() -> fx(() -> !columns.isDisabled())), "le dashboard non si leggono");
        // Una conferma fermerebbe qui: la chiude chi aspetta.
        Platform.runLater(() -> closeIfAsked(title, window));
        prova.check(await(() -> fx(() -> !window.isShowing())), "la dashboard non si chiude");
        prova.check(!asked, "«Dashboard personali» aperta e chiusa chiede se perdere le modifiche");

        fx(() -> DashboardWindow.show(app, profile));
        Stage again = awaitWindow(title);
        Spinner<Integer> changed = columns(again);
        prova.check(await(() -> fx(() -> !changed.isDisabled())), "le dashboard non si leggono di nuovo");
        fx(() -> {
            changed.getValueFactory().setValue(changed.getValue() + 1);
            return null;
        });
        Platform.runLater(() -> closeIfAsked(title, again));
        prova.check(await(() -> fx(() -> !again.isShowing())), "la dashboard modificata non si chiude");
        prova.check(asked, "«Dashboard personali» modificata si chiude senza chiedere");
    }

    private boolean asked;

    private void closeIfAsked(String title, Stage window) {
        asked = false;
        Platform.runLater(() -> titled(title).stream().filter(s -> s != window).forEach(alert -> {
            asked = true;
            prova.check(alert.getOwner() == window, "la conferma di «" + title + "» non è sulla sua finestra");
            ((Button) ((DialogPane) alert.getScene().getRoot()).lookupButton(ButtonType.OK)).fire();
        }));
        closeRequest(window);
    }

    @SuppressWarnings("unchecked")
    private static Spinner<Integer> columns(Stage window) throws Exception {
        return fx(() -> (Spinner<Integer>) ProvaFile.nodes(window.getScene().getRoot())
                .filter(n -> n instanceof Spinner<?> && I18n.t("dash.columns").equals(n.getAccessibleText()))
                .findFirst().orElseThrow());
    }

    /** «Commit» in «Transazioni in sospeso» chiede conferma lì, non sulla finestra principale. */
    private void pending() throws Exception {
        DatabaseSession session = app.sessions().connect(profile).get(30, TimeUnit.SECONDS);
        session.setAutoCommit(false).get(30, TimeUnit.SECONDS);
        session.execute("CREATE TABLE " + TABLE + " (id INTEGER)", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
        prova.check(session.transactionPending(), "la transazione non è in sospeso");
        String title = I18n.t("pending.title");
        opens(title, () -> PendingTransactionsDialog.show(app, () -> { }));
        fx(() -> {
            PendingTransactionsDialog.show(app, () -> { });
            return null;
        });
        Stage window = awaitWindow(title);
        prova.check(await(() -> fx(() -> hasButton(window, "Rollback"))), "manca la transazione in sospeso");
        Platform.runLater(() -> button(window, Button.class, "Rollback").fire());
        prova.check(await(() -> fx(() -> titled(title).size() == 2)), "«Rollback» non chiede conferma");
        Stage alert = fx(() -> titled(title).stream().filter(s -> s != window).findFirst().orElseThrow());
        prova.check(fx(() -> alert.getOwner() == window), "la conferma compare sulla finestra principale");
        fx(() -> {
            ((Button) ((DialogPane) alert.getScene().getRoot()).lookupButton(ButtonType.OK)).fire();
            return null;
        });
        prova.check(await(() -> !session.transactionPending()), "la transazione è ancora in sospeso");
        session.setAutoCommit(true).get(30, TimeUnit.SECONDS);
        fx(() -> {
            window.close();
            return null;
        });
    }

    private static boolean hasButton(Stage window, String text) {
        return ProvaFile.nodes(window.getScene().getRoot())
                .anyMatch(n -> n instanceof Button b && text.equals(b.getText()));
    }
}
