package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.sqleditor.ExecutionPreferences;
import deer.client.app.sqleditor.PlanComparison;
import deer.client.app.sqleditor.ScriptSummary;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.ServerMessage;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.event.Event;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «esecuzione» della prova dell'interfaccia: output del server,
 * {@code @include} e {@code @export}, continua in caso di errore con il
 * riepilogo, risultati accanto, staccati e impilati, limite proposto, prova
 * senza salvare, rete di sicurezza di un ambiente protetto, esegui N volte,
 * confronto dei piani e avviso della query lunga. Sul database d'esempio.
 */
public final class EsecuzioneSmoke {
    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final ConnectionProfile sqlite;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    /** Per ogni stile di dialogo, il pulsante da premere. */
    private final Map<String, ButtonBar.ButtonData> answers = new ConcurrentHashMap<>();
    private final List<String> seen = new ArrayList<>();
    private final java.util.Set<DialogPane> answered = java.util.Collections.newSetFromMap(
            new java.util.WeakHashMap<>());
    private Path work;
    private Path config;
    private DatabaseSession main;

    public EsecuzioneSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> openEditor, ConnectionProfile sqlite, String png,
            Consumer<Boolean> finish, BiConsumer<Stage, String> snapshot) {
        this.stage = stage;
        this.app = app;
        this.openEditor = openEditor;
        this.sqlite = sqlite;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    public void run() {
        try {
            work = Files.createTempDirectory("deer-esecuzione-smoke");
            config = app.platform().directories().config();
            ExecutionPreferences.save(app.writes(), config, new ExecutionPreferences(10_000, 0, 50, 0, false));
        } catch (Exception e) {
            failures.add("preparazione: " + e);
            end();
            return;
        }
        answers.put("exec-limit-dialog", ButtonBar.ButtonData.OK_DONE);
        answers.put("exec-dry-run-confirm", ButtonBar.ButtonData.OK_DONE);
        answers.put("dry-run-dialog", ButtonBar.ButtonData.OK_DONE);
        answers.put("exec-safety-net-dialog", ButtonBar.ButtonData.CANCEL_CLOSE);
        javafx.animation.Timeline answering = new javafx.animation.Timeline(new KeyFrame(Duration.millis(200),
                e -> answerDialogs()));
        answering.setCycleCount(Animation.INDEFINITE);
        answering.play();
        app.sessions().connect(sqlite).whenComplete((s, e) -> javafx.application.Platform.runLater(() -> {
            if (e != null) {
                failures.add("connessione: " + e);
                end();
                return;
            }
            main = s;
            try {
                // Le statistiche servono alla stima delle righe delle tabelle.
                s.execute("ANALYZE", ExecutionOptions.DEFAULT).get();
                s.commit().get();
            } catch (Exception ex) {
                failures.add("ANALYZE: " + ex);
            }
            script();
        }));
    }

    /** Quante righe dice di aver toccato l'ultima prova senza salvare. */
    private String dryRunCount = "";

    /** Risponde ai dialoghi aperti secondo lo stile; un dialogo senza stile noto si conferma con OK. */
    private void answerDialogs() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!w.isShowing() || w.getScene() == null || !(w.getScene().getRoot() instanceof DialogPane pane)
                    || answered.contains(pane)) {
                continue;
            }
            ButtonBar.ButtonData data = ButtonBar.ButtonData.OK_DONE;
            String style = "";
            for (String c : pane.getStyleClass()) {
                if (answers.containsKey(c)) {
                    data = answers.get(c);
                    style = c;
                }
            }
            for (ButtonType t : pane.getButtonTypes()) {
                if (t.getButtonData() == data && pane.lookupButton(t) instanceof Button b) {
                    seen.add(style + ": " + pane.getHeaderText());
                    if (pane.lookup(".dry-run-count") instanceof Label count) {
                        dryRunCount = count.getText();
                    }
                    System.out.println("SMOKE dialogo " + (style.isEmpty() ? "(conferma)" : style) + ": "
                            + pane.getHeaderText() + " → " + t.getText());
                    // Fuori dall'animazione, perché il dialogo esca davvero dal suo ciclo d'attesa.
                    javafx.application.Platform.runLater(b::fire);
                    answered.add(pane);
                    break;
                }
            }
        }
    }

    private SqlEditorTab open(ConnectionProfile profile, String sql) {
        openEditor.accept(profile, sql);
        SqlEditorTab tab = null;
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    tab = e;
                }
            }
        }
        return tab;
    }

    /** Aspetta una condizione, al massimo {@code seconds}, poi va avanti comunque. */
    private void until(BooleanSupplier condition, double seconds, String what, Runnable next) {
        long deadline = System.nanoTime() + (long) (seconds * 1e9);
        PauseTransition p = new PauseTransition(Duration.millis(150));
        p.setOnFinished(e -> {
            boolean ok;
            try {
                ok = condition.getAsBoolean();
            } catch (RuntimeException ex) {
                ok = false;
            }
            // Fuori dall'animazione: il passo dopo può aprire un dialogo modale.
            if (ok) {
                javafx.application.Platform.runLater(next);
            } else if (System.nanoTime() > deadline) {
                failures.add("tempo scaduto: " + what);
                javafx.application.Platform.runLater(next);
            } else {
                p.playFromStart();
            }
        });
        p.play();
    }

    private void idle(SqlEditorTab tab, String what, Runnable next) {
        PauseTransition settle = new PauseTransition(Duration.millis(300));
        settle.setOnFinished(e -> until(() -> !tab.isRunning(), 20, what, next));
        settle.play();
    }

    /** Script con @include, @export, un errore e «continua in caso di errore»; risultati accanto. */
    private void script() {
        try {
            Files.writeString(work.resolve("incluso.sql"), "SELECT 'da incluso' AS origine;\n"
                    + "@export \"accanto.csv\"\nSELECT 10 AS codice;\n");
        } catch (Exception e) {
            failures.add("file incluso: " + e);
        }
        Path csv = work.resolve("export/ordini.csv");
        String text = "SELECT 1 AS uno;\nSELECT * FROM tabella_che_manca;\n@include \"" + work.resolve("incluso.sql")
                + "\"\n@export \"" + csv + "\"\nSELECT id, importo FROM ordini WHERE id <= 10;\nSELECT 2 AS due;\n";
        SqlEditorTab tab = open(sqlite, text);
        ExecutionExtras x = tab.execution();
        x.options().continueOnError().set(true);
        x.options().sideBySide().set(true);
        x.serverOutput().append(List.of(new ServerMessage(ServerMessage.Kind.OUTPUT, "riga uno\nriga due"),
                new ServerMessage(ServerMessage.Kind.WARNING, "avviso")));
        tab.runScript();
        idle(tab, "script", () -> {
            ScriptSummary s = x.summary();
            long lines = 0;
            try {
                lines = Files.exists(csv) ? Files.readAllLines(csv).size() : -1;
            } catch (Exception e) {
                failures.add("lettura del CSV: " + e);
            }
            System.out.println("SMOKE script: istruzioni=" + s.entries().size() + " ok="
                    + s.count(ScriptSummary.Status.OK) + " errori=" + s.count(ScriptSummary.Status.ERROR)
                    + " riepilogo=" + x.summaryShown() + " csv righe=" + lines + " accanto="
                    + (x.layout() == Orientation.HORIZONTAL) + " output server righe=" + x.serverOutput().lines()
                    .size());
            if (s.entries().size() != 6 || s.count(ScriptSummary.Status.ERROR) != 1
                    || s.count(ScriptSummary.Status.OK) != 5) {
                failures.add("riepilogo dello script inatteso: " + s.entries());
            }
            if (!x.summaryShown()) {
                failures.add("il riepilogo non è tra le schede");
            }
            if (lines != 11) {
                failures.add("@export: righe nel CSV " + lines);
            }
            if (s.entries().stream().noneMatch(en -> en.sql().contains("da incluso"))) {
                failures.add("@include non eseguito");
            }
            // La scheda non ha un file: il percorso relativo può partire solo dallo script incluso.
            if (!Files.exists(work.resolve("accanto.csv"))) {
                failures.add("@export di uno script incluso: manca il file accanto allo script");
            }
            if (x.layout() != Orientation.HORIZONTAL) {
                failures.add("i risultati non sono accanto all'editor");
            }
            if (x.serverOutput().lines().size() != 3 || !x.serverOutput().text().contains("[WARNING] avviso")) {
                failures.add("pannello dell'output del server: " + x.serverOutput().text());
            }
            snapshot.accept(stage, base + "-script.png");
            x.options().sideBySide().set(false);
            invalidCommands();
        });
    }

    /**
     * Dopo un comando non valido non parte niente: l'istruzione userebbe il valore vecchio, o il file di un altro
     * {@code @export}. Con «Continua in caso di errore» il resto parte, ma quel file resta com'è.
     */
    private void invalidCommands() {
        long before = sum();
        Path kept = work.resolve("resta.csv");
        try {
            Files.writeString(kept, "com'era");
        } catch (Exception e) {
            failures.add("file da non toccare: " + e);
        }
        String update = "UPDATE ordini SET importo = importo + 1 WHERE id = ";
        String twice = "@export \"" + kept + "\"\n@export \"" + work.resolve("dati.err") + "\"\nSELECT 25;\n";
        List<String> scripts = List.of("@set prova = 1\n@set prova\n" + update + "${prova};", twice + update + "1;",
                "@comando\n" + update + "1;");
        SqlEditorTab tab = open(sqlite, "");
        for (String script : scripts) {
            tab.code().replaceText(script);
            tab.runScript();
            if (tab.isRunning()) {
                failures.add("lo script parte con un comando non valido: " + script);
            }
        }
        idle(tab, "comandi non validi", () -> {
            long after = sum();
            tab.execution().options().continueOnError().set(true);
            tab.code().replaceText(twice);
            tab.runScript();
            idle(tab, "comando non valido, continua", () -> {
                boolean ran = tab.outputText().contains("✓ SELECT 25");
                String text = "";
                try {
                    text = Files.readString(kept);
                } catch (Exception e) {
                    failures.add("lettura del file: " + e);
                }
                System.out.println("SMOKE comandi non validi: somma prima=" + before + " dopo=" + after
                        + " continua=" + ran + " file=" + text);
                if (before != after || !ran || !text.equals("com'era")) {
                    failures.add("un comando non valido non ferma ciò che ne dipende");
                }
                cancelledParameters();
            });
        });
    }

    /** Annullando i parametri i {@code @set} dello script non restano alla scheda; se parte, sì. */
    private void cancelledParameters() {
        SqlEditorTab tab = open(sqlite, "@set cliente = 12");
        tab.runScript();
        String script = "SELECT :prova;\n@set cliente = 419\nSELECT ${cliente};";
        tab.code().replaceText(script);
        answers.put("params-dialog", ButtonBar.ButtonData.CANCEL_CLOSE);
        tab.runScript();
        String cancelled = tab.variables().get("cliente");
        boolean ran = tab.isRunning() || tab.outputText().contains("419");
        answers.put("params-dialog", ButtonBar.ButtonData.OK_DONE);
        tab.runScript();
        idle(tab, "parametri confermati", () -> {
            String confirmed = tab.variables().get("cliente");
            System.out.println("SMOKE parametri: annullati cliente=" + cancelled + " confermati cliente=" + confirmed);
            if (ran || !"12".equals(cancelled) || !"419".equals(confirmed)) {
                failures.add("@set di uno script annullato: cliente=" + cancelled + " poi " + confirmed);
            }
            assignmentsAfterError(0);
        });
    }

    /** Un errore lascia alla scheda solo i {@code @set} raggiunti, anche se sono dopo l'ultima SQL. */
    private void assignmentsAfterError(int scenario) {
        ConnectionProfile profile = ConnectionProfile.create("Prova @set", sqlite.driverId())
                .withDatabase(work.resolve("variabili-" + scenario + ".db").toString());
        SqlEditorTab tab = open(profile, """
                CREATE TABLE traccia_variabili(fase TEXT, id INTEGER);
                @set cliente = 12
                INSERT INTO traccia_variabili VALUES('inizio', ${cliente});
                """);
        tab.execution().options().continueOnError().set(scenario >= 2);
        tab.runScript();
        idle(tab, "variabile iniziale", () -> {
            String error = "SELECT * FROM collaudo_b_assente;\n";
            String set = "@set cliente = 419\n";
            String query = "SELECT ${cliente};";
            tab.code().replaceText(switch (scenario) {
                case 1 -> set + error + query;
                case 3 -> error + set;
                default -> error + set + query;
            });
            tab.runScript();
            idle(tab, "errore prima o dopo @set", () -> {
                tab.code().replaceText("""
                        INSERT INTO traccia_variabili VALUES('verifica', ${cliente});
                        SELECT fase, id FROM traccia_variabili ORDER BY rowid;
                        """);
                tab.runScript();
                idle(tab, "rilettura delle righe dopo @set", () -> {
                    int expected = scenario == 0 ? 12 : 419;
                    var rows = tab.mainResults().loadedRows().stream().map(r -> r.get(0) + " " + r.get(1)).toList();
                    System.out.println("SMOKE variabili dopo errore: atteso=" + expected + " righe=" + rows);
                    if (!rows.equals(List.of("inizio 12", "verifica " + expected))) {
                        failures.add("righe dopo l'errore: atteso " + expected + ", trovato " + rows);
                    }
                    if (scenario < 3) {
                        assignmentsAfterError(scenario + 1);
                    } else {
                        names();
                    }
                });
            });
        });
    }

    /** {@code -- @name} dà il nome alle schede dei risultati; senza, i titoli sono quelli di sempre. */
    private void names() {
        try {
            Files.writeString(work.resolve("nomi.sql"), "-- @name Dal file\nSELECT 3;\n");
        } catch (Exception e) {
            failures.add("file dei nomi: " + e);
        }
        String results = deer.client.app.I18n.t("editor.results");
        SqlEditorTab tab = open(sqlite, "-- @name Clienti attivi\nSELECT 1;\n\nSELECT 2;\n@include \""
                + work.resolve("nomi.sql") + "\"\n-- @name Un nome troppo lungo per una scheda\nSELECT 4;\n");
        tab.runScript();
        idle(tab, "nomi dei risultati", () -> {
            expectTabs(tab, "script", "Clienti attivi", deer.client.app.I18n.t("editor.resultN", 2), "Dal file",
                    "Un nome troppo lungo pe…");
            Tab last = resultTabs(tab).getLast();
            if (!last.getTooltip().getText().startsWith("Un nome troppo lungo per una scheda\n")) {
                failures.add("suggerimento della scheda: " + last.getTooltip().getText());
            }
            // Le schede nuove si aprono con un'animazione: l'immagine si prende dopo.
            PauseTransition opened = new PauseTransition(Duration.millis(600));
            opened.setOnFinished(e -> {
                snapshot.accept(stage, base + "-nomi.png");
                singleNames(tab, results);
            });
            opened.play();
        });
    }

    /** Una sola istruzione: senza nome la scheda fissa torna «Risultati», con il nome lo prende anche una nuova. */
    private void singleNames(SqlEditorTab tab, String results) {
        tab.code().moveTo(tab.text().indexOf("SELECT 2"));
        tab.runCurrent();
        idle(tab, "risultato senza nome", () -> {
            expectTabs(tab, "senza nome", results);
            tab.code().moveTo(tab.text().indexOf("SELECT 1"));
            tab.runCurrent();
            idle(tab, "istruzione con nome", () -> {
                expectTabs(tab, "istruzione", "Clienti attivi");
                tab.runInNewTab();
                idle(tab, "scheda nuova con nome", () -> {
                    expectTabs(tab, "scheda nuova", "Clienti attivi", "Clienti attivi");
                    closedResults();
                });
            });
        });
    }

    /** Chiusa la scheda nuova, o impilato il risultato, la lettura non resta aperta sulla connessione. */
    private void closedResults() {
        SqlEditorTab tab = open(sqlite, "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n"
                + " WHERE i < 100000) SELECT i FROM n");
        tab.runInNewTab();
        idle(tab, "scheda da chiudere", () -> {
            DatabaseSession session = app.sessions().connectEditor(tab, sqlite).join();
            boolean before = session.releaseReads().join();
            Tab result = resultTabs(tab).getLast();
            Node grid = result.getContent();
            tab.execution().detachable().detach(result);
            if (tab.openedResultGrids().noneMatch(view -> view == grid)) {
                failures.add("la chiusura non trova la griglia del risultato staccato");
            }
            tab.execution().detachable().reattach(result);
            result.getTabPane().getTabs().remove(result);
            Event.fireEvent(result, new Event(result, result, Tab.CLOSED_EVENT));
            boolean closed = session.releaseReads().join();
            tab.execution().options().stacked().set(true);
            tab.runScript();
            idle(tab, "impilato con altre righe", () -> {
                boolean stacked = session.releaseReads().join();
                System.out.println("SMOKE letture libere: aperta=" + before + " chiusa=" + closed + " impilata="
                        + stacked);
                if (before || !closed || !stacked) {
                    failures.add("la lettura di un risultato chiuso o impilato resta aperta");
                }
                stacked();
            });
        });
    }

    /** Le schede con un risultato, nell'ordine. */
    private static List<Tab> resultTabs(SqlEditorTab tab) {
        return ((TabPane) tab.getContent().lookup(".results-tabs")).getTabs().stream()
                .filter(t -> t.getContent() instanceof ResultsView).toList();
    }

    private void expectTabs(SqlEditorTab tab, String what, String... titles) {
        List<String> found = resultTabs(tab).stream().map(Tab::getText).toList();
        System.out.println("SMOKE nomi (" + what + "): " + found);
        if (!found.equals(List.of(titles))) {
            failures.add("nomi delle schede (" + what + "): " + found);
        }
    }

    /** Risultati impilati, poi la scheda staccata in una finestra e riattaccata. */
    private void stacked() {
        SqlEditorTab tab = open(sqlite, "SELECT * FROM clienti LIMIT 3;\nSELECT COUNT(*) AS n FROM ordini;\n");
        ExecutionExtras x = tab.execution();
        x.options().stacked().set(true);
        tab.runScript();
        idle(tab, "impilati", () -> {
            int size = x.stacked().size();
            System.out.println("SMOKE impilati: sezioni=" + size);
            if (size != 2) {
                failures.add("risultati impilati: " + size + " sezioni");
            }
            snapshot.accept(stage, base + "-stacked.png");
            Tab t = x.stackedTab();
            x.detachable().detach(t);
            boolean detached = x.detachable().isDetached(t);
            boolean window = Window.getWindows().stream().anyMatch(w -> w instanceof Stage st && st.isShowing()
                    && st.getScene() != null && st.getScene().getRoot() == x.stacked().getParent());
            x.detachable().reattachAll();
            boolean back = !x.detachable().isDetached(t) && t.getContent() == x.stacked();
            System.out.println("SMOKE stacca: staccata=" + detached + " finestra=" + window + " riattaccata=" + back);
            if (!detached || !back) {
                failures.add("staccare e riattaccare la scheda dei risultati non funziona");
            }
            limit();
        });
    }

    /** Una lettura senza limite su una tabella oltre la soglia propone il limite del dialetto. */
    private void limit() {
        try {
            ExecutionPreferences.save(app.writes(), config, new ExecutionPreferences(10_000, 500, 50, 0, false));
        } catch (Exception e) {
            failures.add("preferenze: " + e);
        }
        SqlEditorTab tab = open(sqlite, "SELECT * FROM ordini");
        ExecutionExtras x = tab.execution();
        tab.runCurrent();
        idle(tab, "limite", () -> {
            var last = x.summary().entries().isEmpty() ? null : x.summary().entries().getLast();
            boolean asked = seen.stream().anyMatch(s -> s.startsWith("exec-limit-dialog"));
            System.out.println("SMOKE limite: chiesto=" + asked + " righe=" + (last == null ? -1 : last.rows())
                    + " sql=" + (last == null ? "" : last.sql().replace('\n', ' ')));
            if (!asked || last == null || last.rows() != 50 || !last.sql().contains("LIMIT 50")) {
                failures.add("limite proposto non applicato");
            }
            slowEstimate();
        });
    }

    /**
     * Una stima che non arriva in tempo non salta il controllo: per una
     * lettura senza limite si propone il limite, per una modifica si chiede
     * conferma (qui «Annulla», e la modifica non si fa).
     */
    private void slowEstimate() {
        answers.put("exec-affected-dialog", ButtonBar.ButtonData.CANCEL_CLOSE);
        long before = sum();
        SqlEditorTab read = open(sqlite, "SELECT * FROM ordini");
        read.execution().slowEstimates(java.time.Duration.ofMillis(300));
        seen.clear();
        read.runCurrent();
        idle(read, "stima lenta (lettura)", () -> {
            var last = read.execution().summary().entries().isEmpty() ? null
                    : read.execution().summary().entries().getLast();
            boolean asked = seen.stream().anyMatch(s -> s.startsWith("exec-limit-dialog"));
            System.out.println("SMOKE stima lenta lettura: chiesto=" + asked + " sql="
                    + (last == null ? "" : last.sql().replace('\n', ' ')));
            if (!asked || last == null || !last.sql().contains("LIMIT 50")) {
                failures.add("stima lenta: lettura senza limite eseguita senza chiedere");
            }
            SqlEditorTab write = open(sqlite, "UPDATE ordini SET importo = importo * 2 WHERE id <= 3");
            write.execution().slowEstimates(java.time.Duration.ofMillis(300));
            seen.clear();
            write.runCurrent();
            until(() -> seen.stream().anyMatch(s -> s.startsWith("exec-affected-dialog")), 15, "stima lenta (modifica)",
                    () -> idle(write, "stima lenta (modifica)", () -> {
                        long after = sum();
                        System.out.println("SMOKE stima lenta modifica: " + seen + " somma prima=" + before
                                + " dopo=" + after);
                        if (before != after || before < 0) {
                            failures.add("stima lenta: modifica eseguita senza conferma");
                        }
                        answers.remove("exec-affected-dialog");
                        cascadeEffect();
                    }));
        });
    }

    /** «Mostra l'effetto a catena»: la finestra si apre e si chiude, e il database resta com'era. */
    private void cascadeEffect() {
        answers.put("cascade-dialog", ButtonBar.ButtonData.CANCEL_CLOSE);
        long before = sum();
        SqlEditorTab tab = open(sqlite, "DELETE FROM ordini WHERE id <= 3");
        seen.clear();
        tab.showCascade();
        until(() -> seen.stream().anyMatch(s -> s.startsWith("cascade-dialog")), 15, "effetto a catena", () -> {
            if (before != sum()) {
                failures.add("effetto a catena: il database è cambiato");
            }
            answers.remove("cascade-dialog");
            dryRun();
        });
    }

    /** «Prova senza salvare»: conta, mostra prima e dopo, e il database resta com'era. */
    private void dryRun() {
        long before = sum();
        SqlEditorTab tab = open(sqlite, "@set limite = 99");
        tab.runScript();
        tab.code().replaceText("""
                @set limite = 3
                UPDATE ordini SET importo = importo * 2 WHERE id <= ${limite} RETURNING id;
                """);
        tab.code().selectAll();
        tab.execution().dryRun();
        until(() -> seen.stream().anyMatch(s -> s.startsWith("dry-run-dialog")), 15, "prova senza salvare", () -> {
            long after = sum();
            String header = seen.stream().filter(s -> s.startsWith("dry-run-dialog")).findFirst().orElse("");
            System.out.println("SMOKE prova senza salvare: " + header + " somma prima=" + before + " dopo=" + after);
            if (before != after || before < 0) {
                failures.add("la prova senza salvare ha cambiato i dati");
            }
            if (!"99".equals(tab.variables().get("limite"))) {
                failures.add("la prova senza salvare ha cambiato le variabili della scheda");
            }
            // Con RETURNING il conteggio viene dalle righe restituite.
            if (!dryRunCount.equals(I18n.t("exec.dryRun.affected", 3))) {
                failures.add("la prova senza salvare dice «" + dryRunCount + "»");
            }
            repeat();
        });
    }

    private long sum() {
        try {
            var r = (ExecutionResult.Rows) main.execute("SELECT CAST(SUM(importo) * 100 AS INTEGER) FROM ordini",
                    ExecutionOptions.DEFAULT).get();
            long v = ((Number) r.rows().getFirst().getFirst()).longValue();
            // Senza auto-commit la lettura tiene un blocco sul file: si chiude subito.
            main.rollback().get();
            return v;
        } catch (Exception e) {
            failures.add("somma: " + e);
            return -1;
        }
    }

    /** «Esegui N volte»: cinque esecuzioni, le misure e l'istogramma. */
    private void repeat() {
        SqlEditorTab tab = open(sqlite, "SELECT COUNT(*) FROM ordini o JOIN clienti c ON c.id = o.cliente_id");
        ExecutionExtras x = tab.execution();
        x.repeat();
        until(() -> x.lastRepeat() != null, 10, "finestra di esegui N volte", () -> {
            RepeatDialog d = x.lastRepeat();
            if (d == null) {
                plans();
                return;
            }
            d.setTimes(5);
            d.run();
            until(() -> d.lastStats() != null, 20, "misure di esegui N volte", () -> {
                var s = d.lastStats();
                System.out.println("SMOKE esegui N volte: " + (s == null ? "nessuna misura"
                        : "n=" + s.samples().size() + " min=" + s.min() + " mediana=" + s.median() + " p95="
                                + s.p95() + " max=" + s.max()));
                if (s == null || s.samples().size() != 5 || s.min() > s.max()) {
                    failures.add("esegui N volte senza le cinque misure");
                }
                snapshot.accept(d.stage(), base + "-repeat.png");
                d.stage().close();
                plans();
            });
        });
    }

    /** Fissa un piano, ne mostra un altro, e il confronto segna l'operazione cambiata. */
    private void plans() {
        SqlEditorTab tab = open(sqlite, "SELECT * FROM ordini WHERE importo > 10");
        ExecutionExtras x = tab.execution();
        tab.explain(false);
        idle(tab, "primo piano", () -> {
            x.pinPlan();
            tab.code().replaceText("SELECT * FROM ordini WHERE id = 1");
            tab.explain(false);
            until(() -> x.lastCompare() != null, 15, "confronto dei piani", () -> {
                var w = x.lastCompare();
                var rows = w == null ? List.<PlanComparison.Row>of() : w.table().getItems();
                boolean changed = rows.stream().anyMatch(r -> r.change() != PlanComparison.Change.SAME);
                System.out.println("SMOKE confronto piani: pinned=" + x.hasPinnedPlan() + " righe=" + rows.size()
                        + " cambi=" + rows.stream().map(r -> r.change().name()).toList());
                if (w == null || rows.isEmpty() || !changed) {
                    failures.add("confronto dei piani senza differenze");
                }
                if (w != null) {
                    snapshot.accept(w.stage(), base + "-plans.png");
                    w.stage().close();
                }
                secondPress();
            });
        });
    }

    /** Nell'area vera, tolta una di due righe uguali l'altra tiene il suo a capo, anche con più cursori. */
    private void sameLines() {
        String file = "SELECT hex('X\nA\r\nA\nZ');";
        SqlEditorTab tab = open(sqlite, file);
        int first = tab.code().getText().indexOf("A\n");
        tab.code().replaceText(first, first + 2, "");
        String deleted = tab.text();
        tab.code().undo();
        String undone = tab.text();
        tab.code().redo();
        String redone = tab.text();
        tab.code().undo();
        // Una riga nuova in cima e, nello stesso passo, via la prima «A».
        MultiCaret multi = tab.writing().multiCaret();
        multi.add(0, 0);
        tab.code().selectRange(first, first + 2);
        multi.apply(deer.client.app.sqleditor.MultiEdit.Op.TYPE, List.of("--\n", ""));
        String many = tab.text();
        multi.clear();
        tab.code().undo();
        String expected = "SELECT hex('X\nA\nZ');";
        boolean ok = deleted.equals(expected) && undone.equals(file) && redone.equals(expected)
                && many.endsWith(expected) && many.startsWith("--") && tab.text().equals(file);
        System.out.println("SMOKE righe uguali: " + ok);
        if (!ok) {
            failures.add("a capo di righe uguali: " + List.of(deleted, undone, redone, many, tab.text()).toString()
                    .replace("\r", "\\r").replace("\n", "\\n"));
        }
    }

    /** Mentre un'istruzione gira, le scorciatoie non ne accodano un'altra: dopo «Annulla» partirebbe da sola. */
    private void secondPress() {
        sameLines();
        long before = sum();
        SqlEditorTab tab = open(sqlite, "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c) "
                + "SELECT COUNT(*) FROM c");
        tab.runCurrent();
        until(tab::isRunning, 10, "query senza fine", () -> {
            tab.code().replaceText("UPDATE ordini SET importo = importo + 1 WHERE id = 1");
            List<Runnable> commands = List.of(tab::runCurrent, tab::runScript, tab::runInNewTab, tab::runFromCursor,
                    tab::runScriptInSeparateTabs, () -> tab.explain(false), tab::countRows);
            commands.forEach(Runnable::run);
            boolean stillRunning = tab.isRunning();
            tab.cancel();
            idle(tab, "annullamento con una seconda pressione", () -> {
                // Sulla stessa sessione: legge dopo ciò che fosse rimasto in coda.
                long after = sum();
                int refused = tab.outputText().split(I18n.t("editor.prepare.busy"), -1).length - 1;
                System.out.println("SMOKE seconda pressione: rifiutate=" + refused + " di " + commands.size()
                        + " somma prima=" + before + " dopo=" + after);
                if (!stillRunning || refused != commands.size() || before != after) {
                    failures.add("un comando chiesto mentre un altro è in corso è partito lo stesso");
                }
                stoppedScript();
            });
        });
    }

    /** Fermando la seconda istruzione di quattro, il riepilogo conta le due che non sono partite. */
    private void stoppedScript() {
        SqlEditorTab tab = open(sqlite, "SELECT 1;\nWITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c) "
                + "SELECT COUNT(*) FROM c;\nSELECT 3;\nSELECT 4;");
        ExecutionExtras x = tab.execution();
        x.options().continueOnError().set(true);
        tab.runScript();
        until(() -> x.summary().entries().size() == 1, 10, "prima istruzione dello script da fermare", () -> {
            tab.cancel();
            idle(tab, "script fermato", () -> {
                ScriptSummary s = x.summary();
                List<ScriptSummary.Status> found = s.entries().stream().map(ScriptSummary.Entry::status).toList();
                System.out.println("SMOKE script fermato: " + found);
                if (found.size() != 4 || s.count(ScriptSummary.Status.OK) != 1
                        || s.count(ScriptSummary.Status.SKIPPED) < 2
                        || !s.entries().get(3).sql().contains("SELECT 4")) {
                    failures.add("riepilogo dello script fermato: " + s.entries());
                }
                safetyNet();
            });
        });
    }

    /** Su un ambiente protetto con l'auto-commit, la modifica aspetta commit o rollback. */
    private void safetyNet() {
        ConnectionProfile prod = new ConnectionProfile("smoke-prod", "Esempio PROD", sqlite.driverId(), "", 0,
                sqlite.database(), "", "", Map.of(), Environment.PROD, "", false, true, false,
                sqlite.options());
        long before = sum();
        SqlEditorTab tab = open(prod, "UPDATE ordini SET importo = importo + 1 WHERE id = 1");
        tab.runCurrent();
        until(() -> seen.stream().anyMatch(s -> s.startsWith("exec-safety-net-dialog")), 20, "rete di sicurezza",
                () -> idle(tab, "rete di sicurezza", () -> {
                    long after = sum();
                    var session = app.sessions().session(prod.id());
                    boolean held = session.map(DatabaseSession::hasHeldChange).orElse(true);
                    boolean auto = session.map(DatabaseSession::isAutoCommit).orElse(false);
                    System.out.println("SMOKE rete di sicurezza: rollback scelto, somma prima=" + before + " dopo="
                            + after + " in sospeso=" + held + " auto-commit tornato=" + auto);
                    if (before != after || held || !auto) {
                        failures.add("la rete di sicurezza non ha annullato la modifica");
                    }
                    lockNotice(prod);
                }));
    }

    /** Un DDL in produzione avvisa: la proposta rifiutata e poi accettata, e in nessun caso il DDL gira. */
    private void lockNotice(ConnectionProfile prod) {
        String ddl = "ALTER TABLE ordini ADD COLUMN nota_blocco TEXT";
        answers.put("exec-lock-dialog", ButtonBar.ButtonData.CANCEL_CLOSE);
        SqlEditorTab refused = open(prod, ddl);
        seen.clear();
        refused.runCurrent();
        until(() -> seen.stream().anyMatch(s -> s.startsWith("exec-lock-dialog")), 20, "avviso dei blocchi",
                () -> idle(refused, "proposta rifiutata", () -> {
                    answers.put("exec-lock-dialog", ButtonBar.ButtonData.OTHER);
                    SqlEditorTab accepted = open(prod, ddl);
                    seen.clear();
                    accepted.runCurrent();
                    until(() -> seen.stream().anyMatch(s -> s.startsWith("exec-lock-dialog")), 20,
                            "proposta accettata", () -> idle(accepted, "proposta accettata", () -> {
                                try {
                                    main.execute("SELECT nota_blocco FROM ordini", ExecutionOptions.DEFAULT).get();
                                    failures.add("l'avviso dei blocchi ha lasciato partire il DDL");
                                } catch (Exception expected) {
                                    System.out.println("SMOKE blocchi: DDL non eseguito");
                                }
                                longQuery();
                            }));
                }));
    }

    /** Una query più lunga della soglia mostra l'avviso nella finestra. */
    private void longQuery() {
        try {
            ExecutionPreferences.save(app.writes(), config, new ExecutionPreferences(10_000, 0, 50, 1, false));
        } catch (Exception e) {
            failures.add("preferenze: " + e);
        }
        int toasts = Toast.shownCount();
        SqlEditorTab tab = open(sqlite, "WITH RECURSIVE r(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM r "
                + "WHERE n < 30000000) SELECT COUNT(*) FROM r");
        long start = System.nanoTime();
        tab.runCurrent();
        idle(tab, "query lunga", () -> {
            long ms = (System.nanoTime() - start) / 1_000_000;
            System.out.println("SMOKE query lunga: " + ms + " ms avvisi=" + (Toast.shownCount() - toasts));
            if (ms >= 1500 && Toast.shownCount() <= toasts) {
                failures.add("nessun avviso alla fine della query lunga");
            }
            snapshot.accept(stage, base + "-toast.png");
            end();
        });
    }

    private void end() {
        if (config != null) {
            try {
                ExecutionPreferences.save(app.writes(), config, ExecutionPreferences.defaults());
            } catch (Exception e) {
                failures.add("preferenze: " + e);
            }
        }
        System.out.println("SMOKE esecuzione: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }
}
