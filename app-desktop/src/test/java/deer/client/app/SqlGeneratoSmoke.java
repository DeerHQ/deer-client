package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.grid.SqlGenerator;
import deer.client.app.tools.MultiRunWindow;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.scene.Scene;
import javafx.scene.control.TableView;
import javafx.stage.Stage;

/**
 * «Genera SQL» dal risultato di una query: le istruzioni per una riga
 * scelta valgono solo per quella, eseguite davvero sul motore. Il valore della
 * chiave è uguale al nome della colonna, il caso in cui MySQL e MariaDB, con le
 * virgolette doppie, prendono tutte le righe. Vale per l'editor e per «Esegui
 * su più connessioni».
 *
 * <p>Gira su SQLite dentro il modo «finestre-sql», e su un motore vero con
 * {@code sql-generato <motore>}, nella cartella di {@code scripts/latency-home.py}:
 * la password sta in {@code DEER_CLIENT_TEST_ENGINE_PASSWORD} e resta in memoria.
 */
final class SqlGeneratoSmoke {
    private static final String TABLE = "dc_codici";
    private static final String QUERY = "SELECT codice, quantita FROM " + TABLE + " ORDER BY quantita";

    private final AppContext app;
    private final ProvaFile prova;

    SqlGeneratoSmoke(AppContext app, ProvaFile prova) {
        this.app = app;
        this.prova = prova;
    }

    /** Il modo a sé: la connessione del motore dato, già nella cartella di prova. */
    static void run(AppContext app, String engine, Consumer<Boolean> finished) {
        ProvaFile prova = new ProvaFile("sql-generato");
        prova.run(() -> {
            ConnectionProfile profile = app.connections().all().stream().filter(p -> p.driverId().equals(engine))
                    .findFirst().orElseThrow(() -> new IllegalStateException("nessuna connessione " + engine));
            if (app.plugins().byId(engine).orElseThrow().driverSource() instanceof DriverSource.Download d
                    && !app.drivers().isReady(d)) {
                // Come dopo il consenso: qui nessuno risponde alla finestra che lo chiede.
                app.drivers().download(d.artifact(), n -> { });
            }
            new SqlGeneratoSmoke(app, prova).steps(profile);
        }, finished);
    }

    void steps(ConnectionProfile profile) throws Exception {
        ConnectionProfile twin = new ConnectionProfile(profile.id() + "-altra", profile.name() + " (altra)",
                profile.driverId(), profile.host(), profile.port(), profile.database(), profile.user(),
                profile.customUrl(), profile.properties(), profile.environment(), profile.folder(), profile.readOnly(),
                profile.autoCommit(), profile.savePassword(), profile.options());
        app.connections().save(twin);
        String password = System.getenv("DEER_CLIENT_TEST_ENGINE_PASSWORD");
        if (password != null && !password.isEmpty() && !profile.user().isEmpty()) {
            app.credentials().rememberSecret(profile.id(), Secret.of(password), false);
            app.credentials().rememberSecret(twin.id(), Secret.of(password), false);
        }
        try {
            execute(profile, "DROP TABLE IF EXISTS " + TABLE);
            execute(profile, "CREATE TABLE " + TABLE + " (codice VARCHAR(32) PRIMARY KEY, quantita INT NOT NULL)");
            fill(profile);
            editor(profile);
            whyRows(profile);
            manyConnections(profile, twin);
            if (app.plugins().byId(profile.driverId()).orElseThrow().flavor().batches()) {
                batches(profile);
            }
        } finally {
            execute(profile, "DROP TABLE IF EXISTS " + TABLE);
            fx(() -> {
                app.sessions().disconnect(twin.id());
                return null;
            });
            app.connections().delete(twin.id());
        }
    }

    private void fill(ConnectionProfile profile) throws Exception {
        execute(profile, "INSERT INTO " + TABLE + " VALUES ('codice', 12), ('altro', 31), ('ultimo', 5)");
    }

    private void editor(ConnectionProfile profile) throws Exception {
        SqlEditorTab tab = fx(() -> new SqlEditorTab(app, "prova", profile, QUERY, null));
        Stage window = fx(() -> {
            Stage s = new Stage();
            s.setScene(new Scene(new javafx.scene.control.TabPane(tab), 900, 600));
            s.show();
            // Un dialetto sbagliato, messo prima: il risultato deve portare quello del suo motore. Così la
            // prova vale anche su SQLite, che usa le virgolette doppie come il valore predefinito.
            tab.mainResults().setQuoter(name -> "?" + name);
            tab.mainResults().setLiterals(new deer.client.app.grid.SqlLiterals.Dialect((text, type) -> "?", b -> "?"));
            tab.runCurrent();
            return s;
        });
        try {
            ResultsView view = fx(tab::mainResults);
            if (!await(() -> fx(() -> view.rowCount() == 3))) {
                throw new IllegalStateException("la query dell'editor non finisce: " + fx(tab::outputText));
            }
            onlyTheChosenRow("editor", profile, view);
            execute(profile, generated(view, SqlGenerator.Kind.DELETE));
            prova.check(execute(profile, "SELECT codice FROM " + TABLE + " ORDER BY codice")
                    .equals(List.of("altro", "ultimo")), "editor: il DELETE di una riga ne lascia "
                            + execute(profile, "SELECT codice FROM " + TABLE + " ORDER BY codice"));
            execute(profile, "DELETE FROM " + TABLE);
            fill(profile);
        } finally {
            fx(() -> {
                window.close();
                return null;
            });
        }
    }

    /** Uno script a lotti: nessun parametro chiesto, le variabili vive, ogni risultato nella sua scheda. */
    private void batches(ConnectionProfile profile) throws Exception {
        String script = "SELECT 1 AS [prova;anno]; SELECT 2 AS [prova:anno];\nGO\n"
                + "DECLARE @utente int = 2;\nUPDATE " + TABLE + " SET quantita = 13 WHERE quantita = 12;\n"
                + "SELECT @utente;\nSELECT @utente + 1;\nGO\nSELECT 4;";
        SqlEditorTab tab = fx(() -> new SqlEditorTab(app, "lotti", profile, script, null));
        Stage window = fx(() -> {
            Stage s = new Stage();
            s.setScene(new Scene(new javafx.scene.control.TabPane(tab), 900, 600));
            s.show();
            tab.runScript();
            return s;
        });
        try {
            prova.check(await(() -> fx(() -> !tab.isRunning() && tab.outputText().contains("SELECT 4"))),
                    "lotti: lo script non finisce: " + fx(tab::outputText));
            String output = fx(tab::outputText);
            System.out.println("SMOKE sql-generato lotti:\n" + output.strip());
            prova.check(!output.contains("✗"), "lotti: un'istruzione è fallita: " + output);
            List<String> titles = fx(() -> ProvaFile.nodes(window.getScene().getRoot())
                    .filter(javafx.scene.control.TabPane.class::isInstance)
                    .flatMap(n -> ((javafx.scene.control.TabPane) n).getTabs().stream())
                    .filter(t -> t.getContent() instanceof ResultsView v && v.rowCount() == 1)
                    .map(javafx.scene.control.Tab::getText).toList());
            prova.check(titles.size() == 5, "lotti: risultati mostrati " + titles);
        } finally {
            fx(() -> {
                window.close();
                return null;
            });
        }
    }

    /** «Perché queste righe?»: l'ultimo passo conta come la query. */
    private void whyRows(ConnectionProfile profile) throws Exception {
        var w = fx(() -> deer.client.app.tools.WhyRowsWindow.show(app, profile, null,
                "SELECT codice FROM " + TABLE + " WHERE quantita > 10",
                app.plugins().byId(profile.driverId()).orElseThrow().flavor(), s -> { }));
        try {
            fx(() -> {
                w.count();
                return null;
            });
            prova.check(await(() -> fx(() -> !w.busy() && w.counts().equals(List.of(3L, 2L)))),
                    "perché queste righe: " + fx(w::counts));
        } finally {
            fx(() -> {
                w.stage().close();
                return null;
            });
        }
    }

    private void manyConnections(ConnectionProfile profile, ConnectionProfile twin) throws Exception {
        MultiRunWindow w = fx(() -> MultiRunWindow.show(app, profile, QUERY, null, (p, s) -> { }));
        try {
            fx(() -> {
                w.choose(twin.id(), true);
                w.run();
                return null;
            });
            if (!await(() -> fx(() -> !w.busy() && view(w) != null && view(w).rowCount() == 3))) {
                throw new IllegalStateException("«più connessioni» non mostra le righe");
            }
            onlyTheChosenRow("più connessioni", profile, fx(() -> view(w)));
        } finally {
            fx(() -> {
                w.stage().close();
                return null;
            });
        }
    }

    /** Sceglie la riga con la chiave uguale al nome della colonna: la SELECT generata trova solo lei. */
    private void onlyTheChosenRow(String where, ConnectionProfile profile, ResultsView view) throws Exception {
        fx(() -> {
            TableView<?> grid = (TableView<?>) view.lookup(".table-view");
            grid.getSelectionModel().clearSelection();
            // In ordine di quantità: ultimo, codice, altro.
            grid.getSelectionModel().select(1);
            return null;
        });
        String select = generated(view, SqlGenerator.Kind.SELECT);
        System.out.println("SMOKE sql-generato " + where + ": " + select.strip());
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        // Il nome com'è nel database: un motore può portare in maiuscolo quello scritto senza virgolette.
        ExecutionResult.Rows empty = (ExecutionResult.Rows) fx(() -> app.sessions().connect(profile))
                .thenCompose(s -> s.execute("SELECT codice FROM " + TABLE + " WHERE 1 = 0",
                        new ExecutionOptions(200, 200, true))).get(60, TimeUnit.SECONDS);
        String column = empty.columns().getFirst().label();
        prova.check(select.contains(plugin.quoteIdentifier(column) + " = " + plugin.textLiteral("codice",
                java.sql.Types.VARCHAR)), where + ": non è il dialetto del motore: " + select);
        prova.check(execute(profile, select).equals(List.of("codice")), where + ": la SELECT di una riga ne trova "
                + execute(profile, select));
    }

    private static String generated(ResultsView view, SqlGenerator.Kind kind) throws Exception {
        String sql = fx(() -> view.generateSql(kind));
        return sql.replace(SqlGenerator.PLACEHOLDER_TABLE, TABLE).strip().replaceAll(";$", "");
    }

    private static ResultsView view(MultiRunWindow w) {
        return ProvaFile.nodes(w.stage().getScene().getRoot()).filter(ResultsView.class::isInstance)
                .map(ResultsView.class::cast).findFirst().orElse(null);
    }

    /** Esegue con la conferma; di una lettura rende la prima colonna. */
    private List<String> execute(ConnectionProfile profile, String sql) throws Exception {
        ExecutionResult r = fx(() -> app.sessions().connect(profile))
                .thenCompose(s -> s.execute(sql, new ExecutionOptions(200, 200, true))).get(60, TimeUnit.SECONDS);
        return r instanceof ExecutionResult.Rows rows
                ? rows.rows().stream().map(row -> String.valueOf(row.getFirst())).toList() : List.of();
    }
}
