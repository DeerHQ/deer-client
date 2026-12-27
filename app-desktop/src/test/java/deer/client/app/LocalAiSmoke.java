package deer.client.app;

import deer.client.ai.AiConfig;
import deer.client.ai.ProviderPreset;
import deer.client.ai.SchemaContext;
import deer.client.ai.local.LocalAi;
import deer.client.ai.local.LocalModel;
import deer.client.app.ai.AiCalls;
import deer.client.app.ai.AiPreferencesPage;
import deer.client.app.ai.AiSettings;
import deer.client.app.shell.PreferencesSections;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Labeled;
import javafx.stage.Stage;

/**
 * Il modo «ai-locale» di {@link UiSmoke}: le preferenze AI con Deer AI SQL
 * scelto (la sezione «Scarica modello» al posto di indirizzo e chiave) e,
 * se {@code DEER_CLIENT_LLAMA_SERVER} e {@code DEER_CLIENT_TEST_GGUF} indicano
 * un {@code llama-server} e il modello, una richiesta vera dall'assistente.
 * Senza di loro non scarica niente e non usa la rete.
 */
final class LocalAiSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final Path dir;
    private final List<String> problems = new ArrayList<>();
    private Stage prefsStage;

    LocalAiSmoke(Stage stage, AppContext app, MainWindow window, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        Path p = Path.of(png).toAbsolutePath().getParent();
        this.dir = p == null ? Path.of(".").toAbsolutePath() : p;
    }

    void run() {
        try {
            String gguf = System.getenv("DEER_CLIENT_TEST_GGUF");
            boolean real = gguf != null && System.getenv(LocalAi.SERVER_VARIABLE) != null;
            LocalAi local = LocalAi.shared().orElseThrow();
            if (real) {
                // Il modello già sul disco, come dopo «Scarica modello»: un collegamento e il segno di completo.
                Path models = Files.createDirectories(local.modelFile().getParent());
                Files.deleteIfExists(local.modelFile());
                Files.createSymbolicLink(local.modelFile(), Path.of(gguf));
                Files.writeString(models.resolve(LocalModel.DEER_AI_SQL_1.fileName() + ".ready"),
                        LocalModel.DEER_AI_SQL_1.sha256());
            }
            AiSettings.save(app, AiConfig.of(ProviderPreset.DEER_AI, "", ""));
            AiPreferencesPage prefs = new AiPreferencesPage(app);
            prefsStage = new Stage();
            prefsStage.setScene(new Scene((Parent) prefs.node(), 720, 520));
            prefsStage.getScene().getStylesheets().setAll(stage.getScene().getStylesheets());
            prefsStage.show();
            Node root = prefs.node();
            Files.createDirectories(dir);
            // Che cosa c'è sul disco si guarda in sottofondo.
            whenKnown(0, () -> {
                try {
                    afterShown(root, real);
                } catch (RuntimeException e) {
                    problems.add("eccezione: " + e);
                    end("errore");
                }
            });
        } catch (Exception e) {
            problems.add("preparazione: " + e);
            end("errore");
        }
    }

    private void whenKnown(int attempt, Runnable then) {
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(50));
        p.setOnFinished(e -> Platform.runLater(() -> {
            if (LocalAi.shared().orElseThrow().known().isPresent() || attempt == 200) {
                then.run();
            } else {
                whenKnown(attempt + 1, then);
            }
        }));
        p.play();
    }

    private void afterShown(Node root, boolean real) {
        {
                String texts = texts(root);
                check(texts.contains(I18n.t("ai.local.download")), "manca «Scarica modello»: " + texts);
                check(!visibleLabel(root, I18n.t("ai.prefs.key")), "la chiave si vede ancora");
                check(!visibleLabel(root, I18n.t("ai.prefs.baseUrl")), "l'indirizzo si vede ancora");
                check(real ? texts.contains(I18n.t("ai.local.ready"))
                        : texts.contains(I18n.t("ai.local.missing", "").replace(".", "").strip()),
                        "stato sbagliato: " + texts);
                UiSmoke.snapshot(prefsStage, dir.resolve("ai-locale-prefs.png").toString());
                if (!real) {
                    check(AiCalls.problem(app).isPresent(), "senza modello l'assistente dovrebbe dire che manca");
                    menuAssistant();
                    return;
                }
                check(AiCalls.problem(app).isEmpty(), "l'assistente non è pronto: " + AiCalls.problem(app));
                SchemaContext.Table clienti = new SchemaContext.Table("main", "clienti", false, List.of(
                        new SchemaContext.Column("id", "integer", false),
                        new SchemaContext.Column("nome", "text", false),
                        new SchemaContext.Column("citta", "text", true)), List.of("id"), List.of());
                long t0 = System.nanoTime();
                AiCalls.send(app, AiCalls.builder().generate(new SchemaContext("SQLite", List.of(clienti), Map.of(),
                        false), "Quanti clienti ci sono per ogni città?"), null).whenComplete((text, e) ->
                        Platform.runLater(() -> {
                            long ms = (System.nanoTime() - t0) / 1_000_000;
                            if (e != null) {
                                problems.add("richiesta: " + e);
                            } else {
                                String low = text.toLowerCase(java.util.Locale.ROOT);
                                check(low.contains("count(") && low.contains("group by"), "risposta: " + text);
                                System.out.println("SMOKE ai-locale risposta in " + ms + " ms:\n" + text);
                            }
                            realBar();
                        }));
        }
    }

    /** Con il modello vero: pulsante AI, domanda, Invio, e la query compare nell'editor senza partire. */
    private void realBar() {
        // Un editor nuovo senza database; deve prendere l'unico aperto.
        window.aiDock().openEditor(null, "");
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(1.5));
        p.setOnFinished(e -> {
            Node bar = stage.getScene().getRoot().lookupAll(".editor-toolbar").stream().filter(Node::isVisible)
                    .findFirst().orElseThrow();
            ((javafx.scene.control.ToolBar) bar).getItems().stream()
                    .filter(n -> n instanceof javafx.scene.control.Button b
                            && I18n.t("editor.aiButton").equals(b.getText()))
                    .findFirst().ifPresent(n -> ((javafx.scene.control.Button) n).fire());
            Node ask = stage.getScene().getRoot().lookupAll(".ai-ask-bar").stream().filter(Node::isVisible)
                    .findFirst().orElse(null);
            check(ask != null, "la barra della domanda non si apre");
            if (ask == null) {
                end("con il modello vero");
                return;
            }
            Object db = ((javafx.scene.control.ComboBox<?>) ask.lookup(".combo-box")).getValue();
            check(db instanceof deer.client.core.ConnectionProfile cp && cp.name().contains("Negozio"),
                    "la barra non mostra il database scelto: " + db);
            System.out.println("SMOKE ai-locale: database nella barra=" + (db instanceof deer.client.core.ConnectionProfile cp ? cp.name() : db));
            javafx.scene.control.TextField field = (javafx.scene.control.TextField) ask.lookup(".text-field");
            field.setText("Quanti ordini ha fatto ogni cliente?");
            long t0 = System.nanoTime();
            field.fireEvent(new javafx.event.ActionEvent());
            waitInserted(ask, t0, 0);
        });
        p.play();
    }

    private void waitInserted(Node ask, long t0, int tries) {
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(500));
        p.setOnFinished(e -> {
            org.fxmisc.richtext.CodeArea code = stage.getScene().getRoot().lookupAll(".code-area").stream()
                    .filter(n -> n instanceof org.fxmisc.richtext.CodeArea c && c.isVisible())
                    .map(n -> (org.fxmisc.richtext.CodeArea) n).findFirst().orElse(null);
            String text = code == null ? "" : code.getText().toLowerCase(java.util.Locale.ROOT);
            if (!text.contains("select") && tries < 180) {
                waitInserted(ask, t0, tries + 1);
                return;
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            check(text.contains("count(") && text.contains("ordini"), "barra: query sbagliata: " + text
                    + " | stato: " + texts(ask));
            check(texts(ask).contains(I18n.t("ai.ask.done")), "barra: manca «" + I18n.t("ai.ask.done") + "»");
            UiSmoke.snapshot(stage, dir.resolve("ai-locale-barra-query.png").toString());
            System.out.println("SMOKE ai-locale barra in " + ms + " ms:\n" + (code == null ? "" : code.getText()));
            if (code == null) {
                end("con il modello vero");
                return;
            }
            // Correggi: una query sbagliata, verificata, corretta dal modello e riverificata.
            code.replaceText("SELEC nome, COUNT(*) FROM clienti GROUP BY nome;");
            code.moveTo(3);
            long t1 = System.nanoTime();
            button(ask, I18n.t("ai.ask.fix")).fire();
            waitStatus(ask, I18n.t("ai.ask.fixed"), 0, () -> {
                String fixed = code.getText();
                check(fixed.toLowerCase(java.util.Locale.ROOT).startsWith("select ")
                        && fixed.toLowerCase(java.util.Locale.ROOT).contains("from clienti") && !fixed.contains(";;"),
                        "Correggi: testo inatteso: " + fixed);
                UiSmoke.snapshot(stage, dir.resolve("ai-locale-correggi.png").toString());
                System.out.println("SMOKE ai-locale Correggi in " + (System.nanoTime() - t1) / 1_000_000
                        + " ms:\n" + fixed);
                end("con il modello vero");
            });
        });
        p.play();
    }

    /** «Assistente AI…» dal menu, senza un editor aperto: si apre il pannello AI con quello che manca. */
    private void menuAssistant() {
        javafx.scene.control.MenuItem item = null;
        for (Node n : stage.getScene().getRoot().lookupAll(".menu-bar")) {
            for (javafx.scene.control.Menu m : ((javafx.scene.control.MenuBar) n).getMenus()) {
                for (javafx.scene.control.MenuItem i : m.getItems()) {
                    if (I18n.t("ai.menu").equals(i.getText())) {
                        item = i;
                    }
                }
            }
        }
        check(item != null, "voce «" + I18n.t("ai.menu") + "» non trovata");
        boolean editorOpen = !stage.getScene().getRoot().lookupAll(".sql-editor").isEmpty();
        if (item == null || editorOpen) {
            System.out.println("SMOKE ai-locale: menu non provato (editor aperto=" + editorOpen + ")");
            end("senza modello");
            return;
        }
        if (window.aiDock().isShowing()) {
            window.aiDock().toggle();
        }
        item.fire();
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(500));
        p.setOnFinished(e -> {
            check(window.aiDock().isShowing(), "«Assistente AI…» senza editor non apre niente");
            String t = texts(stage.getScene().getRoot());
            check(t.contains(I18n.t("ai.local.notDownloaded")), "il pannello non dice che il modello manca");
            UiSmoke.snapshot(stage, dir.resolve("ai-locale-menu.png").toString());
            System.out.println("SMOKE ai-locale: menu senza editor → pannello AI=" + window.aiDock().isShowing());
            Platform.runLater(this::preferencesDialog);
        });
        p.play();
    }

    /**
     * Le Preferenze vere: scheda Assistente AI, «Scarica modello», e la
     * conferma deve stare sopra la finestra delle preferenze. Si annulla:
     * nessun download.
     */
    private void preferencesDialog() {
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(1));
        p.setOnFinished(e -> {
            try {
                javafx.stage.Window prefs = javafx.stage.Window.getWindows().stream()
                        .filter(w -> w.isShowing() && w != stage && w.getScene() != null
                                && texts(w.getScene().getRoot()).contains(I18n.t("prefs.title")))
                        .findFirst().orElseThrow(() -> new IllegalStateException("preferenze non aperte"));
                PreferencesSections sections = (PreferencesSections) prefs.getScene()
                        .getRoot().lookup(".prefs-sections").getParent();
                sections.all().stream().filter(s -> I18n.t("ai.prefs.title").equals(s.title())).findFirst()
                        .ifPresent(sections::select);
                javafx.scene.control.Button get = prefs.getScene().getRoot().lookupAll(".button").stream()
                        .filter(n -> n instanceof javafx.scene.control.Button b
                                && I18n.t("ai.local.download").equals(b.getText()))
                        .map(n -> (javafx.scene.control.Button) n).findFirst()
                        .orElseThrow(() -> new IllegalStateException("«Scarica modello» non c'è nelle preferenze"));
                check(!get.isDisabled() && get.isVisible(), "«Scarica modello» spento o nascosto");
                javafx.animation.PauseTransition q = new javafx.animation.PauseTransition(
                        javafx.util.Duration.seconds(1));
                q.setOnFinished(e2 -> {
                    javafx.stage.Window alert = javafx.stage.Window.getWindows().stream()
                            .filter(w -> w.isShowing() && w.getScene() != null
                                    && w != prefs && w != stage
                                    && texts(w.getScene().getRoot()).contains(
                                            I18n.t("ai.local.confirm", "x").split("\n")[0]))
                            .findFirst().orElse(null);
                    check(alert != null, "la conferma del download non si apre");
                    if (alert instanceof javafx.stage.Stage st) {
                        check(st.getOwner() == prefs, "la conferma non è sopra le preferenze");
                        UiSmoke.snapshot(st, dir.resolve("ai-locale-conferma.png").toString());
                        System.out.println("SMOKE ai-locale: conferma sopra le preferenze=" + (st.getOwner() == prefs));
                        st.getScene().getRoot().lookupAll(".button").stream()
                                .filter(n -> n instanceof javafx.scene.control.Button b && b.isCancelButton())
                                .findFirst().ifPresent(n -> ((javafx.scene.control.Button) n).fire());
                    }
                    Platform.runLater(() -> {
                        check(!java.nio.file.Files.exists(LocalAi.shared().orElseThrow().modelFile()),
                                "annullato, ma il download è partito");
                        prefs.getScene().getRoot().lookupAll(".button").stream()
                                .filter(n -> n instanceof javafx.scene.control.Button b && b.isCancelButton())
                                .findFirst().ifPresent(n -> ((javafx.scene.control.Button) n).fire());
                        Platform.runLater(this::editorButton);
                    });
                });
                q.play();
                Platform.runLater(get::fire);
            } catch (RuntimeException ex) {
                problems.add("preferenze: " + ex);
                end("errore");
            }
        });
        p.play();
        PreferencesDialog.show(app);
    }

    /** Il pulsante «AI» accanto a Esegui, nell'editor SQL: apre l'assistente, che dice che cosa manca. */
    private void editorButton() {
        window.aiDock().openEditor(app.connections().all().getFirst(), "SELECT 1");
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(1.5));
        p.setOnFinished(e -> {
            try {
                javafx.scene.control.ToolBar bar = stage.getScene().getRoot().lookupAll(".editor-toolbar").stream()
                        .filter(Node::isVisible).map(n -> (javafx.scene.control.ToolBar) n).findFirst()
                        .orElseThrow(() -> new IllegalStateException("nessun editor aperto"));
                List<Node> items = bar.getItems();
                javafx.scene.control.Button aiButton = items.stream()
                        .filter(n -> n instanceof javafx.scene.control.Button b
                                && I18n.t("editor.aiButton").equals(b.getText()))
                        .map(n -> (javafx.scene.control.Button) n).findFirst()
                        .orElseThrow(() -> new IllegalStateException("manca il pulsante AI"));
                int at = items.indexOf(aiButton);
                int runAt = items.stream().filter(n -> n instanceof javafx.scene.control.Button b
                        && I18n.t("editor.runButton").equals(b.getText())).findFirst().map(items::indexOf).orElse(-1);
                check(runAt >= 0 && at - runAt <= 4, "il pulsante AI non è vicino a Esegui");
                UiSmoke.snapshot(stage, dir.resolve("ai-locale-editor.png").toString());
                Platform.runLater(aiButton::fire);
                javafx.animation.PauseTransition q = new javafx.animation.PauseTransition(
                        javafx.util.Duration.seconds(1));
                q.setOnFinished(e2 -> {
                    Node askBar = stage.getScene().getRoot().lookupAll(".ai-ask-bar").stream()
                            .filter(Node::isVisible).findFirst().orElse(null);
                    check(askBar != null, "il pulsante AI non apre la barra della domanda");
                    check(askBar != null && texts(askBar).contains(I18n.t("ai.local.notDownloaded")),
                            "la barra non dice che il modello manca");
                    UiSmoke.snapshot(stage, dir.resolve("ai-locale-barra.png").toString());
                    System.out.println("SMOKE ai-locale: pulsante AI accanto a Esegui apre la barra="
                            + (askBar != null));
                    if (askBar == null) {
                        end("senza modello");
                        return;
                    }
                    button(askBar, I18n.t("ai.ask.fix")).fire();
                    waitStatus(askBar, I18n.t("ai.ask.valid"), 0, () -> {
                        System.out.println("SMOKE ai-locale: Correggi su una query giusta → valida");
                        end("senza modello");
                    });
                });
                q.play();
            } catch (RuntimeException ex) {
                problems.add("editor: " + ex);
                end("errore");
            }
        });
        p.play();
    }

    private static javafx.scene.control.Button button(Node in, String text) {
        return in.lookupAll(".button").stream()
                .filter(n -> n instanceof javafx.scene.control.Button b && text.equals(b.getText()))
                .map(n -> (javafx.scene.control.Button) n).findFirst()
                .orElseThrow(() -> new IllegalStateException("manca il pulsante «" + text + "»"));
    }

    /** Aspetta (fino a 90 s) che la barra mostri un testo, poi va avanti; se non arriva, lo segna. */
    private void waitStatus(Node bar, String expected, int tries, Runnable then) {
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(500));
        p.setOnFinished(e -> {
            String t = texts(bar);
            if (t.contains(expected)) {
                then.run();
            } else if (tries < 180) {
                waitStatus(bar, expected, tries + 1, then);
            } else {
                problems.add("la barra non mostra «" + expected + "»: " + t);
                then.run();
            }
        });
        p.play();
    }

    private static String texts(Node n) {
        StringBuilder b = new StringBuilder();
        collect(n, b);
        return b.toString();
    }

    private static void collect(Node n, StringBuilder b) {
        if (!n.isVisible()) {
            return;
        }
        if (n instanceof Labeled l && l.getText() != null) {
            b.append(l.getText()).append(" | ");
        }
        if (n instanceof javafx.scene.control.ScrollPane s && s.getContent() != null) {
            collect(s.getContent(), b);
        }
        if (n instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                collect(c, b);
            }
        }
    }

    private static boolean visibleLabel(Node n, String text) {
        return java.util.Arrays.asList(texts(n).split(" \\| ")).contains(text);
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            problems.add(problem);
        }
    }

    private void end(String how) {
        if (prefsStage != null) {
            prefsStage.close();
        }
        LocalAi.shared().ifPresent(LocalAi::stop);
        System.out.println("SMOKE ai-locale (" + how + "): problemi=" + problems);
        UiSmoke.finishSmoke(app, window, problems.isEmpty());
    }
}
