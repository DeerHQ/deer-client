package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;
import static deer.client.app.ProvaFile.window;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.stage.Stage;

/**
 * «Disconnetti» con una transazione aperta, mentre un altro programma legge lo stesso file SQLite: il commit
 * aspetta il lettore, la finestra no.
 */
final class DisconnettiInAttesaSmoke {
    private final AppContext app;
    private final ProvaFile prova;
    private final String base;

    DisconnettiInAttesaSmoke(AppContext app, ProvaFile prova, String base) {
        this.app = app;
        this.prova = prova;
        this.base = base;
    }

    void steps() throws Exception {
        Path file = Files.createTempDirectory("disconnetti").resolve("prova.db");
        // Il lettore si libera a mano: SQLite aspetta più di quanto duri la prova.
        ConnectionProfile p = new ConnectionProfile("disconnetti", "Disconnetti", "sqlite", "", 0, file.toString(), "",
                "", Map.of("busy_timeout", "60000"), Environment.DEV, "", false, false, false, null);
        try (Connection reader = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement st = reader.createStatement()) {
            st.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, n INTEGER)");
            st.execute("INSERT INTO t VALUES (1, 10)");
            DatabaseSession session = fx(() -> app.sessions().connect(p)).get(20, TimeUnit.SECONDS);
            reader.setAutoCommit(false);
            read(st);
            session.execute("UPDATE t SET n = 11 WHERE id = 1", ExecutionOptions.DEFAULT).get(20, TimeUnit.SECONDS);

            CompletableFuture<Boolean> first = disconnect(p);
            prova.check(await(() -> fx(() -> window(title()) != null)), "«Disconnetti» non chiede niente");
            fx(() -> {
                DialogPane pane = (DialogPane) window(title()).getScene().getRoot();
                ((Button) pane.lookupButton(pane.getButtonTypes().stream().filter(t -> t.getText().equals("Commit"))
                        .findFirst().orElseThrow())).fire();
                return null;
            });
            // La finestra che dice di aspettare compare solo se il thread JavaFX è libero.
            prova.check(await(() -> fx(DisconnettiInAttesaSmoke::waiting) != null), "l'attesa del commit non si vede");
            fx(() -> {
                UiSmoke.snapshot(waiting(), base + "-disconnetti-in-attesa.png");
                return null;
            });
            fx(() -> {
                ((Button) ((DialogPane) waiting().getScene().getRoot()).lookupButton(ButtonType.CANCEL)).fire();
                return null;
            });
            prova.check(!first.get(20, TimeUnit.SECONDS) && fx(() -> app.sessions().isOpen(p.id())),
                    "«Annulla» durante l'attesa ha disconnesso lo stesso");

            CompletableFuture<Boolean> second = disconnect(p);
            prova.check(await(() -> fx(DisconnettiInAttesaSmoke::waiting) != null),
                    "riprovando non si aspetta il commit già chiesto");
            reader.rollback();
            prova.check(second.get(20, TimeUnit.SECONDS) && !fx(() -> app.sessions().isOpen(p.id())),
                    "finito il commit la connessione resta aperta");
            prova.check(read(st) == 11, "la modifica confermata non è nel file");
            prova.check(await(() -> fx(() -> window(title()) == null)), "la finestra dell'attesa resta aperta");
            reader.rollback();
        }
    }

    private CompletableFuture<Boolean> disconnect(ConnectionProfile p) {
        CompletableFuture<Boolean> closed = new CompletableFuture<>();
        Platform.runLater(() -> closed.complete(app.sessions().disconnect(p.id())));
        return closed;
    }

    private static String title() {
        return I18n.t("tx.pending.title");
    }

    /** La finestra dell'attesa, o {@code null}: ha lo stesso titolo della domanda, ma non il pulsante «Commit». */
    private static Stage waiting() {
        Stage w = window(title());
        String text = I18n.t("tx.pending.waiting", "Disconnetti");
        return w != null && nodes(w.getScene().getRoot()).anyMatch(n -> n instanceof Label l && text.equals(l.getText()))
                ? w : null;
    }

    private static int read(Statement st) throws Exception {
        try (var rs = st.executeQuery("SELECT n FROM t WHERE id = 1")) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
