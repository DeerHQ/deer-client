package deer.client.app.editor;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.window;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ProvaFile;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.DatabaseSession;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;

/**
 * Un DDL che conferma da solo le modifiche in sospeso, su H2: l'editor lo dice prima di eseguirlo. Con
 * «Annulla» la modifica resta da confermare; con OK è confermata, e la scheda non mostra più una transazione.
 */
public final class CommitImplicitoSmoke {
    private final AppContext app;
    private final ProvaFile prova;
    private final Function<ConnectionProfile, SqlEditorTab> openEditor;

    /** @param openEditor apre un editor vuoto su una connessione, sul thread JavaFX, e lo rende */
    public CommitImplicitoSmoke(AppContext app, ProvaFile prova,
            Function<ConnectionProfile, SqlEditorTab> openEditor) {
        this.app = app;
        this.prova = prova;
        this.openEditor = openEditor;
    }

    public void steps() throws Exception {
        String db = Files.createTempDirectory("deer-implicito").resolve("implicito").toString();
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + db); var st = c.createStatement()) {
            st.execute("CREATE TABLE NOTE (TESTO VARCHAR(20))");
            st.execute("INSERT INTO NOTE VALUES ('prima')");
        }
        ConnectionProfile h2 = new ConnectionProfile("smoke-h2-849", "Commit implicito (H2)", "h2", "", 0, db, "", "",
                Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
        app.connections().save(h2);
        SqlEditorTab tab = fx(() -> openEditor.apply(h2));
        try {
            run(tab, "SELECT TESTO FROM NOTE");
            prova.check(await(() -> fx(() -> tab.openSession().isPresent())), "la connessione H2 non si apre");
            DatabaseSession session = fx(() -> tab.openSession().orElseThrow());
            session.setAutoCommit(false).join();
            run(tab, "UPDATE NOTE SET TESTO = 'dopo' WHERE TESTO = 'prima'");
            prova.check(await(session::transactionPending), "la modifica non resta in sospeso");

            run(tab, "CREATE TABLE ALTRA (N INT)");
            answer(ButtonType.CANCEL);
            prova.check(await(() -> fx(tab::outputText).contains(I18n.t("editor.notExecuted"))),
                    "«Annulla» non si legge nell'output: " + fx(tab::outputText));
            prova.check(session.transactionPending(), "«Annulla» ha chiuso la transazione");

            run(tab, "CREATE TABLE ALTRA (N INT)");
            answer(ButtonType.OK);
            prova.check(await(() -> fx(tab::outputText).contains(I18n.t("editor.implicitCommit"))),
                    "l'output non dice che la modifica è confermata: " + fx(tab::outputText));
            prova.check(!session.transactionPending(), "dopo il DDL la sessione crede ancora di poter annullare");
        } finally {
            fx(() -> {
                tab.getTabPane().getTabs().remove(tab);
                return app.sessions().disconnect(h2.id());
            });
            app.connections().delete(h2.id());
        }
    }

    /**
     * Senza aspettare la fine: la domanda tiene fermo il lavoro finché non si risponde. Aspetta invece che sia finita
     * l'istruzione di prima: mentre una gira, la scheda non ne accoda un'altra.
     */
    private void run(SqlEditorTab tab, String sql) throws Exception {
        prova.check(await(() -> fx(() -> !tab.isRunning())), "la scheda è ancora occupata prima di " + sql);
        Platform.runLater(() -> tab.runText(sql));
    }

    private void answer(ButtonType answer) throws Exception {
        String title = I18n.t("editor.confirm.title");
        Button ok = awaitOk(title);
        String question = fx(() -> ((DialogPane) ok.getScene().getRoot()).getContentText());
        prova.check(question != null && question.contains(I18n.t("editor.commitsPending")),
                "la domanda non dice che le modifiche si confermano: " + question);
        fx(() -> {
            ((Button) ((DialogPane) ok.getScene().getRoot()).lookupButton(answer)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> window(title) == null)), "la domanda resta aperta");
    }
}
