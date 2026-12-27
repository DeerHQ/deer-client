package deer.client.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.simulation.Simulations;
import deer.client.core.ConnectionProfile;
import deer.client.core.SimulationMode;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.simulation.SimulationPrompt;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.ToggleButton;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «simulazione» di {@link UiSmoke}: accende la simulazione
 * dall'interruttore dell'editor, con un modello finto al posto del servizio
 * locale, e prova che banner, colore e segni compaiono; che una SELECT
 * mostra righe simulate segnate, coerenti con il COUNT; che DELETE e DROP
 * cambiano solo il mondo simulato; che la sessione vera rifiuta ogni
 * istruzione; e, spenta la simulazione, che il database di prova è come
 * prima e che al modello non è arrivato nessun dato vero. Prima di accendere,
 * ANALYZE sul database vero di prova: i conteggi di una tabella
 * mostrano la stima di {@code sqlite_stat1}, non le 20 righe del campione, e
 * la nota sulla fonte compare una volta sola nell'Output.
 */
final class SimulazioneSmoke {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int RIGHE = 20;
    /** Le righe vere di ordini: le dà sqlite_stat1 dopo ANALYZE, e la simulazione le riporta nei conteggi. */
    private static final int STIMA = 1000;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private SqlEditorTab tab;
    private String snapshotId;

    SimulazioneSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    /** Il modello finto: righe semplici per ogni colonna, chiavi esterne verso le prime tre righe. */
    private CompletableFuture<String> model(String system, String user) {
        requests.add(user);
        return CompletableFuture.supplyAsync(() -> {
            try {
                JsonNode req = JSON.readTree(user);
                int n = req.get("rows_per_table").asInt();
                ObjectNode root = JSON.createObjectNode();
                root.put("version", SimulationPrompt.VERSION);
                ObjectNode tables = root.putObject("tables");
                req.get("tables").properties().forEach(e -> {
                    ArrayNode rows = tables.putArray(e.getKey());
                    for (int i = 1; i <= n; i++) {
                        ObjectNode row = rows.addObject();
                        for (JsonNode c : e.getValue().get("columns")) {
                            String name = c.get("name").asText();
                            String type = c.get("type").asText().toUpperCase(java.util.Locale.ROOT);
                            if (name.endsWith("_id")) {
                                row.put(name, (i - 1) % 3 + 1);
                            } else if (type.contains("INT")) {
                                row.put(name, i);
                            } else if (type.contains("REAL") || type.contains("NUM") || type.contains("DOUB")) {
                                row.put(name, i * 2.5);
                            } else {
                                row.put(name, "finto " + i);
                            }
                        }
                    }
                });
                return JSON.writeValueAsString(root);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
    }

    void run() {
        Simulations.useModelForTests(this::model);
        window.openEditor(profile, "SELECT COUNT(*) FROM ordini", false);
        later(1.5, () -> {
            tab = window.currentEditor().orElse(null);
            if (tab == null) {
                failures.add("editor non aperto");
                end();
                return;
            }
            analizza();
            ToggleButton toggle = tab.simulation().toggle();
            check(!toggle.isSelected() && !SimulationMode.isOn(profile.id()), "all'avvio la simulazione è spenta");
            toggle.fire();
            later(0.4, this::accesa);
        });
    }

    /**
     * ANALYZE sul database vero di prova, fuori dalla simulazione: crea
     * sqlite_stat1, da cui la simulazione legge le righe di ordini.
     */
    private void analizza() {
        try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + profile.database());
                var st = c.createStatement()) {
            st.execute("ANALYZE");
            try (var rs = st.executeQuery("SELECT stat FROM sqlite_stat1 WHERE tbl = 'ordini' LIMIT 1")) {
                String stat = rs.next() ? rs.getString(1) : "";
                System.out.println("SMOKE ANALYZE: sqlite_stat1 ordini=" + stat);
                check(stat.startsWith(STIMA + " "), "ANALYZE scrive la statistica di ordini: " + stat);
            }
        } catch (java.sql.SQLException e) {
            failures.add("ANALYZE sul database di prova: " + e);
        }
    }

    private void accesa() {
        Node banner = tab.getContent().lookup("#simulation-banner");
        boolean visible = banner != null && banner.isVisible();
        boolean color = tab.getContent().getStyleClass().contains("simulation-on");
        boolean title = tab.getStyleClass().contains("tab-simulation");
        System.out.println("SMOKE simulazione accesa: stato=" + SimulationMode.isOn(profile.id()) + " banner="
                + visible + " colore=" + color + " titolo=" + title);
        check(SimulationMode.isOn(profile.id()), "l'interruttore accende la simulazione");
        check(visible && color && title, "banner, colore e segno della scheda");
        snapshot("accesa");
        run("SELECT COUNT(*) FROM ordini", () -> {
            Object count = first();
            ResultsView view = tab.mainResults();
            System.out.println("SMOKE COUNT simulato: " + count + " segnato=" + view.isSimulated() + " nota="
                    + view.simulationNote());
            check(count instanceof Number n && n.intValue() == STIMA,
                    "COUNT(*) mostra la stima del catalogo (" + STIMA + "), non il campione (" + RIGHE + ")");
            check(view.simulationNote().contains(String.valueOf(RIGHE)),
                    "sotto la griglia: la stima e il numero del campione");
            check(view.isSimulated(), "il risultato è segnato come simulato");
            snapshotId = MainWindowExtras.saveSnapshot(app, tab);
            check(!snapshotId.isEmpty(), "salvataggio del risultato simulato");
            run("SELECT o.id, c.nome FROM ordini o JOIN clienti c ON c.id = o.cliente_id WHERE o.importo > 20", () -> {
                int join = tab.mainResults().rowCount();
                run("SELECT COUNT(*) FROM ordini WHERE importo > 20", () -> {
                    Object c = first();
                    System.out.println("SMOKE join=" + join + " conteggio con lo stesso filtro=" + c);
                    check(c instanceof Number n && n.intValue() == join * (STIMA / RIGHE),
                            "il join è del campione e il COUNT con lo stesso filtro è scalato: " + join + " x "
                                    + STIMA / RIGHE);
                    snapshot("select");
                    modifiche();
                });
            });
        });
    }

    private void modifiche() {
        run("DELETE FROM ordini WHERE id <= 5", () -> run("SELECT COUNT(*) FROM ordini", () -> {
            Object c = first();
            System.out.println("SMOKE dopo DELETE simulato: " + c);
            check(c instanceof Number n && n.intValue() == STIMA - 5 * (STIMA / RIGHE),
                    "il DELETE toglie la stessa parte della stima");
            run("DROP TABLE ordini", () -> {
                barriera();
                nota();
                snapshot("modifiche");
                Simulations.set(profile, false);
                later(0.5, this::spenta);
            });
        }));
    }

    /** La riga «ℹ» con la fonte della stima compare una volta sola per tabella, non a ogni istruzione. */
    private void nota() {
        String prefix = I18n.t("simulation.estimate.source", "\u0001", "\u0002").split("\u0001")[0];
        String out = tab.outputText();
        int times = out.split(java.util.regex.Pattern.quote(prefix), -1).length - 1;
        System.out.println("SMOKE nota sulla fonte nell'Output: " + times);
        check(times == 1, "la fonte della stima compare una volta sola nell'Output: " + times);
    }

    /** La sessione vera, se è aperta, rifiuta ogni istruzione. */
    private void barriera() {
        Optional<DatabaseSession> s = app.sessions().session(profile.id());
        if (s.isEmpty()) {
            System.out.println("SMOKE barriera: sessione dell'editor mai aperta");
            return;
        }
        String refused = "";
        try {
            s.get().execute("SELECT COUNT(*) FROM ordini", ExecutionOptions.DEFAULT).join();
            failures.add("la sessione vera ha eseguito una SELECT in simulazione");
        } catch (CompletionException e) {
            refused = String.valueOf(e.getCause().getMessage());
        }
        System.out.println("SMOKE barriera: " + refused);
        check(refused.contains("Simulazione"), "la sessione vera rifiuta in simulazione");
    }

    private void spenta() {
        Node banner = tab.getContent().lookup("#simulation-banner");
        check(banner == null || !banner.isVisible(), "spenta, il banner sparisce");
        check(!tab.getStyleClass().contains("tab-simulation"), "spenta, il segno della scheda sparisce");
        Fx.on(app.sessions().connect(profile), s -> {
            long real = -1;
            try {
                var r = (ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM ordini", ExecutionOptions.DEFAULT)
                        .join();
                real = ((Number) r.rows().getFirst().getFirst()).longValue();
            } catch (RuntimeException e) {
                failures.add("lettura vera dopo la simulazione: " + e);
            }
            boolean leaked = requests.stream().anyMatch(q -> q.contains("Ada") || q.contains("Londra"));
            System.out.println("SMOKE spenta: ordini veri=" + real + " richieste al modello=" + requests.size()
                    + " dati veri nelle richieste=" + leaked);
            check(real == 1000, "il database vero è come prima: 1000 ordini");
            check(!leaked, "al modello non arriva nessun dato vero");
            check(requests.size() == 1, "una richiesta sola: ordini e clienti insieme");
            snapshot("spenta");
            ripristino();
        }, e -> {
            failures.add("connessione vera: " + e);
            end();
        });
    }

    /** Il campione rimane riconoscibile anche in un editor riaperto a simulazione spenta. */
    private void ripristino() {
        String sql = "SELECT COUNT(*) FROM ordini";
        window.openEditor(profile, sql, false);
        tab = window.currentEditor().orElseThrow();
        MainWindowExtras.restoreSnapshotLater(app, tab, snapshotId);
        waitFor(() -> tab.mainResults().showsSnapshot(), 0, () -> {
            ResultsView restored = tab.mainResults();
            check(restored.isSimulated(), "il risultato ripristinato conserva il contrassegno simulato");
            check(restored.snapshotRows().columns().stream().anyMatch(c -> c.label().equals("simulato")),
                    "la copia del risultato ripristinato include la colonna simulato");
            check(!tab.simulation().active(), "ripristinare il risultato non riaccende la simulazione");
            run(sql, () -> {
                check(!tab.mainResults().isSimulated() && !tab.mainResults().showsSnapshot(),
                        "la nuova esecuzione reale sostituisce il risultato salvato");
                conPassword();
            });
        });
    }

    /**
     * Una connessione che chiede la password, ancora chiusa. La prima
     * istruzione simulata apre la connessione dei metadati: la finestra della
     * password deve comparire sul thread dell'interfaccia, poi la simulazione
     * risponde. Il driver H2 passa dal JDBC generico, che non è un file.
     */
    private void conPassword() {
        ConnectionProfile p;
        try {
            Class<?> driver = Class.forName("org.h2.Driver");
            java.nio.file.Path jar = java.nio.file.Path.of(driver.getProtectionDomain().getCodeSource().getLocation()
                    .toURI());
            java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("deer-sim-password");
            String url = "jdbc:h2:file:" + dir.resolve("negozio").toAbsolutePath();
            try (var c = java.sql.DriverManager.getConnection(url, "sa", ""); var st = c.createStatement()) {
                st.execute("CREATE TABLE CLIENTI (ID INTEGER PRIMARY KEY, NOME VARCHAR(40) NOT NULL)");
                st.execute("INSERT INTO CLIENTI VALUES (1, 'Ada'), (2, 'Grace')");
            }
            p = new ConnectionProfile("smoke-sim-password", "Con password (H2)", "generic", "", 0, "", "sa", url,
                    java.util.Map.of(), deer.client.core.Environment.DEV, "", false, true, false,
                    deer.client.core.ConnectionOptions.DEFAULTS.withDriver(List.of(jar.toString()),
                            "org.h2.Driver"));
        } catch (Exception e) {
            failures.add("preparazione del profilo con password: " + e);
            end();
            return;
        }
        try {
            app.connections().save(p);
        } catch (Exception e) {
            failures.add("salvataggio del profilo con password: " + e);
        }
        window.connectionsChangedForTest();
        ConnectionProfile withPassword = p;
        check(app.sessions().session(p.id()).isEmpty(), "la connessione con password è chiusa");
        Simulations.set(p, true);
        window.openEditor(p, "SELECT COUNT(*) FROM CLIENTI", false);
        later(1.0, () -> {
            tab = window.currentEditor().orElse(null);
            if (tab == null) {
                failures.add("editor con password non aperto");
                end();
                return;
            }
            int before = requests.size();
            tab.code().moveTo(0);
            tab.runCurrent();
            answerPassword(0, () -> waitFor(() -> !tab.isRunning(), 0, () -> {
                System.out.println("SMOKE con password, output: " + tab.outputText().replace("\n", " | "));
                Object count = first();
                boolean simulated = tab.mainResults().isSimulated();
                System.out.println("SMOKE con password: COUNT simulato=" + count + " segnato=" + simulated
                        + " richieste nuove=" + (requests.size() - before) + " sessione aperta="
                        + app.sessions().session(withPassword.id()).isPresent());
                check(count instanceof Number n && n.intValue() == RIGHE,
                        "senza statistiche (H2) e con la password da chiedere la prima istruzione si simula sul campione");
                check(simulated, "il risultato con password è segnato");
                snapshot("password");
                Simulations.set(withPassword, false);
                end();
            }));
        });
    }

    /** Aspetta la finestra della password e conferma la password vuota di H2. */
    private void answerPassword(int tries, Runnable then) {
        for (javafx.stage.Window w : javafx.stage.Window.getWindows()) {
            if (w.isShowing() && w.getScene() != null
                    && w.getScene().getRoot().lookup(".password-field") instanceof javafx.scene.control.PasswordField f
                    && w.getScene().getRoot() instanceof javafx.scene.control.DialogPane pane) {
                System.out.println("SMOKE con password: finestra della password sul thread dell'interfaccia="
                        + javafx.application.Platform.isFxApplicationThread());
                f.setText("");
                ((javafx.scene.control.Button) pane.lookupButton(javafx.scene.control.ButtonType.OK)).fire();
                later(0.3, then);
                return;
            }
        }
        if (tries > 50) {
            failures.add("la finestra della password non compare");
            then.run();
            return;
        }
        later(0.1, () -> answerPassword(tries + 1, then));
    }

    private Object first() {
        List<List<Object>> rows = tab.mainResults().loadedRows();
        return rows.isEmpty() || rows.getFirst().isEmpty() ? null : rows.getFirst().getFirst();
    }

    /** Scrive l'istruzione nell'editor, la esegue e aspetta che finisca. */
    private void run(String sql, Runnable then) {
        tab.code().replaceText(sql);
        tab.code().moveTo(0);
        tab.runCurrent();
        waitFor(() -> !tab.isRunning(), 0, then);
    }

    private void waitFor(BooleanSupplier done, int tries, Runnable then) {
        if (done.getAsBoolean() || tries > 100) {
            if (tries > 100) {
                failures.add("l'esecuzione simulata non finisce");
            }
            later(0.3, then);
            return;
        }
        later(0.1, () -> waitFor(done, tries + 1, then));
    }

    private void end() {
        Simulations.useModelForTests(null);
        System.out.println("SMOKE simulazione: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void snapshot(String name) {
        UiSmoke.snapshot(stage, base + "-simulazione-" + name + ".png");
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
