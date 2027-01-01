package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.shell.PendingTransactionsDialog;
import deer.client.app.tools.TransactionDialog;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DriverSource;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * «Transazione e isolamento» e «Transazioni in sospeso» con una transazione che tiene un lock senza
 * modifiche, e con una fallita alla prima istruzione. Gira su un motore il cui driver sa se il
 * server è in una transazione, con {@code transazione-aperta postgresql}, nella cartella di
 * {@code scripts/latency-home.py}: la password sta in {@code DEER_CLIENT_TEST_ENGINE_PASSWORD}.
 */
final class TransazioneApertaSmoke {
    private static final String TABLE = "dc_contese";

    private final AppContext app;
    private final String png;
    private final ProvaFile prova;

    private TransazioneApertaSmoke(AppContext app, String png, ProvaFile prova) {
        this.app = app;
        this.png = png;
        this.prova = prova;
    }

    static void run(AppContext app, String engine, String png, Consumer<Boolean> finished) {
        ProvaFile prova = new ProvaFile("transazione-aperta");
        prova.run(() -> {
            ConnectionProfile profile = app.connections().all().stream().filter(p -> p.driverId().equals(engine))
                    .findFirst().orElseThrow(() -> new IllegalStateException("nessuna connessione " + engine));
            if (app.plugins().byId(engine).orElseThrow().driverSource() instanceof DriverSource.Download d
                    && !app.drivers().isReady(d)) {
                app.drivers().download(d.artifact(), n -> { });
            }
            String password = System.getenv("DEER_CLIENT_TEST_ENGINE_PASSWORD");
            if (password != null && !password.isEmpty()) {
                app.credentials().rememberSecret(profile.id(), Secret.of(password), false);
            }
            new TransazioneApertaSmoke(app, png, prova).steps(profile);
        }, finished);
    }

    /** La striscia delle attese con dati finti: compare con la sessione giusta e sparisce. */
    private void strip() throws Exception {
        var graph = new deer.client.engine.WaitGraph(List.of(
                new deer.client.db.LockWait("2", "1", "anna", "prova", "UPDATE t SET n = 1", 720),
                new deer.client.db.LockWait("3", "2", "", "", "", -1)));
        boolean[] shown = fx(() -> {
            var bar = new deer.client.app.editor.BlockingBar(java.util.Optional::empty, () -> 5,
                    new deer.client.app.editor.BlockingBar.Actions(() -> { }, commit -> { }));
            bar.show(new deer.client.engine.BlockingSnapshot("", "2", graph, java.util.OptionalInt.empty()), true,
                    true);
            boolean waiting = bar.isVisible();
            bar.state(false, false);
            return new boolean[] {waiting, bar.isVisible()};
        });
        prova.check(shown[0], "attese: la striscia non compare");
        prova.check(!shown[1], "attese: la striscia resta dopo la fine della transazione");
    }

    private void steps(ConnectionProfile profile) throws Exception {
        strip();
        DatabaseSession s = fx(() -> app.sessions().connect(profile)).get(60, TimeUnit.SECONDS);
        execute(s, "DROP TABLE IF EXISTS " + TABLE);
        execute(s, "CREATE TABLE " + TABLE + " (id integer PRIMARY KEY, nota text NOT NULL)");
        execute(s, "INSERT INTO " + TABLE + " VALUES (2, 'seconda')");
        try {
            s.setAutoCommit(false).get(20, TimeUnit.SECONDS);
            fx(() -> {
                TransactionDialog.show(app, profile);
                return null;
            });
            expect("ferma", "tools.tx.none", true, true, 0);
            execute(s, "SELECT * FROM " + TABLE + " WHERE id = 2 FOR UPDATE");
            expect("lock", "tools.tx.unchanged", false, false, 1);
            click("#tx-rollback");
            expect("annullata", "tools.tx.none", true, true, 0);
            s.execute("SELECT 1 / 0", ExecutionOptions.DEFAULT).handle((r, e) -> null).get(20, TimeUnit.SECONDS);
            expect("fallita", "tools.tx.failed", true, false, 1);
            click("#tx-rollback");
            expect("ricominciata", "tools.tx.none", true, true, 0);
        } finally {
            s.rollback().get(20, TimeUnit.SECONDS);
            s.setAutoCommit(true).get(20, TimeUnit.SECONDS);
            execute(s, "DROP TABLE IF EXISTS " + TABLE);
        }
    }

    /** Lo stato scritto nella finestra, i due pulsanti, e quante transazioni ha l'elenco. */
    private void expect(String step, String key, boolean commitOff, boolean rollbackOff, int listed)
            throws Exception {
        boolean shown = await(() -> fx(() -> window().getScene().getRoot().lookupAll(".tool-status").stream()
                .anyMatch(n -> n instanceof Label l && l.getText().endsWith(I18n.t(key)))));
        prova.check(shown, step + ": lo stato non dice «" + I18n.t(key) + "»");
        prova.check(fx(() -> button("#tx-commit").isDisabled()) == commitOff, step + ": Commit");
        prova.check(fx(() -> button("#tx-rollback").isDisabled()) == rollbackOff, step + ": Rollback");
        List<DatabaseSession> pending = fx(() -> PendingTransactionsDialog.pending(app));
        prova.check(pending.size() == listed, step + ": in elenco " + pending.size());
        System.out.println("SMOKE transazione-aperta " + step + ": in elenco " + pending.size());
        fx(() -> {
            UiSmoke.snapshot(window(), png.replace(".png", "-" + step + ".png"));
            return null;
        });
        if (listed > 0) {
            fx(() -> {
                PendingTransactionsDialog.show(app, () -> { });
                return null;
            });
            Thread.sleep(300);
            fx(() -> {
                Stage list = stage(I18n.t("pending.title"));
                UiSmoke.snapshot(list, png.replace(".png", "-" + step + "-elenco.png"));
                list.close();
                return null;
            });
        }
    }

    private void click(String id) throws Exception {
        fx(() -> {
            button(id).fire();
            return null;
        });
    }

    private Button button(String id) {
        return (Button) window().getScene().getRoot().lookup(id);
    }

    private static Stage window() {
        return Window.getWindows().stream().filter(w -> w.getScene() != null
                && w.getScene().getRoot().lookup("#tx-rollback") != null).map(Stage.class::cast).findFirst()
                .orElseThrow(() -> new IllegalStateException("«Transazione e isolamento» non è aperta"));
    }

    private static Stage stage(String title) {
        return Window.getWindows().stream().filter(w -> w instanceof Stage s && title.equals(s.getTitle()))
                .map(Stage.class::cast).findFirst().orElseThrow();
    }

    private static void execute(DatabaseSession s, String sql) throws Exception {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).get(60, TimeUnit.SECONDS);
    }
}
