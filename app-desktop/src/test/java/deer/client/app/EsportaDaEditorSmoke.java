package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.DatabaseSession;
import deer.client.transfer.ExportFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;

/**
 * «Tutte le righe» di un editor con una connessione sua, in commit manuale: legge ciò che l'editor ha in
 * sospeso, chiede prima di ripetere una modifica, e il rollback dell'editor annulla anche quella.
 */
final class EsportaDaEditorSmoke {
    private static final String UPDATE = "UPDATE conti SET n = n + 1 WHERE id = 1 RETURNING n";

    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova;
    private Path database;

    EsportaDaEditorSmoke(AppContext app, MainWindow window, ProvaFile prova) {
        this.app = app;
        this.window = window;
        this.prova = prova;
    }

    void steps() throws Exception {
        Path folder = Files.createTempDirectory("deer-esporta");
        database = folder.resolve("conti.db");
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + database); var st = c.createStatement()) {
            st.execute("CREATE TABLE conti (id INTEGER PRIMARY KEY, n INTEGER NOT NULL)");
            st.execute("INSERT INTO conti VALUES (1, 0)");
        }
        ConnectionProfile p = new ConnectionProfile("esporta", "esporta", "sqlite", "", 0, database.toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS
                        .withEditorConnection(ConnectionOptions.EditorConnection.PER_EDITOR));
        app.connections().save(p);
        SqlEditorTab tab = fx(() -> {
            window.openEditor(p, UPDATE, false);
            return window.currentEditor().orElseThrow();
        });
        DatabaseSession session = app.sessions().connectEditor(tab, p).join();
        session.setAutoCommit(false).join();
        Path file = folder.resolve("righe.csv");
        ResultsView.useExportChooser((format, name) -> file);
        try {
            run(tab, UPDATE);
            exportAll(tab);
            answer(ButtonType.CANCEL);
            prova.check(session.transactionLog().size() == 1 && !Files.exists(file),
                    "«Annulla» ha ripetuto la modifica: " + session.transactionLog());

            exportAll(tab);
            answer(ButtonType.OK);
            expect(file, "2");
            prova.check(session.transactionLog().equals(List.of(UPDATE, UPDATE)),
                    "la modifica ripetuta non è nella transazione dell'editor: " + session.transactionLog());
            prova.check("0".equals(saved()), "l'export ha confermato la modifica: fuori si legge " + saved());

            run(tab, "SELECT n FROM conti");
            Files.delete(file);
            exportAll(tab);
            expect(file, "2");

            session.rollback().join();
            prova.check("0".equals(saved()), "dopo il rollback resta una modifica: " + saved());
            prova.check(app.sessions().session(p.id()).isEmpty(), "l'export ha aperto la connessione condivisa");
        } finally {
            ResultsView.useExportChooser(null);
        }
    }

    private void run(SqlEditorTab tab, String sql) throws Exception {
        fx(() -> {
            tab.code().replaceText(sql);
            tab.code().moveTo(0);
            tab.runCurrent();
            return null;
        });
        prova.check(await(() -> fx(() -> !tab.isRunning() && sql.equals(tab.mainResults().getUserData())
                && tab.mainResults().rowCount() == 1)), "nessun risultato per " + sql);
    }

    /** «Esporta», «Tutte le righe», CSV: la voce apre una domanda, quindi non si aspetta. */
    private static void exportAll(SqlEditorTab tab) throws Exception {
        MenuItem item = fx(() -> nodes(tab.mainResults()).filter(MenuButton.class::isInstance)
                .flatMap(n -> ((MenuButton) n).getItems().stream())
                .filter(i -> I18n.t("results.exportAll").equals(i.getText()))
                .flatMap(i -> ((Menu) i).getItems().stream())
                .filter(i -> (ExportFormat.CSV.displayName() + "…").equals(i.getText())).findFirst().orElseThrow());
        Platform.runLater(item::fire);
    }

    private void answer(ButtonType type) throws Exception {
        String title = I18n.t("results.exportAll");
        Button ok = awaitOk(title);
        press((DialogPane) ok.getScene().getRoot(), type, title);
    }

    private void press(DialogPane pane, ButtonType type, String title) throws Exception {
        fx(() -> {
            ((Button) pane.lookupButton(type)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> ProvaFile.window(title) == null)), "«" + title + "» resta aperta");
    }

    /** Chiude l'avviso di fine export e controlla la riga scritta. */
    private void expect(Path file, String value) throws Exception {
        String title = I18n.t("results.exportMenu");
        prova.check(await(() -> fx(() -> ProvaFile.window(title) != null
                && ProvaFile.window(title).getScene().getRoot() instanceof DialogPane)), "l'export non finisce");
        DialogPane pane = fx(() -> (DialogPane) ProvaFile.window(title).getScene().getRoot());
        press(pane, pane.getButtonTypes().contains(ButtonType.CLOSE) ? ButtonType.CLOSE : ButtonType.OK, title);
        List<String> lines = Files.exists(file) ? Files.readAllLines(file) : List.of();
        prova.check(!lines.isEmpty() && value.equals(lines.getLast().replace("\"", "")),
                "nel file c'è " + lines + " invece di " + value);
    }

    /** Il valore che vede un altro programma. */
    private String saved() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + database);
                var r = c.createStatement().executeQuery("SELECT n FROM conti")) {
            return r.next() ? r.getString(1) : null;
        }
    }
}
