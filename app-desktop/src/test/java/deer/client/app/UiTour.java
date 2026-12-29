package deer.client.app;

import deer.client.analysis.dashboard.Tile;
import deer.client.app.editor.ResultsView;
import deer.client.app.grid.AnalysisPanels;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javafx.animation.AnimationTimer;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Giro guidato dell'app vera sui dati di prova, per il video e gli screenshot
 * del README. Ogni passo fa qualcosa nell'interfaccia e, se ha un nome, salva
 * uno screenshot {@code <cartella>/<nome>.png}. Con la cartella dei
 * fotogrammi registra anche fino a sedici fotogrammi al secondo, con i menu e
 * le finestre aperte sopra la principale. Il nome del fotogramma dice a quale
 * millisecondo è, e {@code timeline.tsv} le didascalie con il loro inizio.
 *
 * <p>Il video dura circa settanta secondi: pagina iniziale, autocompletamento,
 * griglia con i tipi, grafico, errore sottolineato, piano, filtri e
 * raggruppamento, riferimenti con una chiave virtuale, diagramma ER,
 * connessione PROD, costruttore di query, dashboard, chat AI (con il servizio
 * finto su 127.0.0.1), «Cerca ovunque» e il tema. Dopo il video, senza
 * registrare, salva gli screenshot delle finestre (SSH, copia di tabelle,
 * transazione, preferenze).
 *
 * <p>I dati li prepara {@code scripts/tour-home.py}. Si lancia con {@code -PsmokeArgs=tour} e le proprietà di sistema
 * {@code smoke.png} (la cartella degli screenshot) e, se serve il video,
 * {@code tour.frames}.
 */
final class UiTour {
    private static final String QUERY = "SELECT c.name, c.city, COUNT(*) AS orders, ROUND(SUM(o.amount), 2) AS total\n"
            + "FROM customers c\nJOIN orders o ON o.customer_id = c.id\nGROUP BY c.name, c.city\nORDER BY total DESC\nLIMIT 10;";
    /** La query del giro, scritta in due pezzi: l'autocompletamento si apre dopo «o.». */
    private static final String PART1 = QUERY.substring(0, QUERY.indexOf("o.customer_id") + 2);
    private static final String PART2 = QUERY.substring(PART1.length());
    /** Una colonna che customers non ha: l'analisi la sottolinea prima di eseguire. */
    private static final String SEMANTIC = "SELECT name, city, credit\nFROM customers\nWHERE surname = 'Hopper';";

    /** Gli screenshot al doppio dei pixel, per gli schermi ad alta densità; i fotogrammi per un video 1080p. */
    private static final double SHOT_SCALE = 2;
    private static final double FRAME_SCALE = 1.5;
    private static final long FRAME_NANOS = 60_000_000L;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Path shots;
    private final Path frames;
    private final List<String> problems = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private final ExecutorService writer = Executors.newFixedThreadPool(4);
    private int frame;
    private long started;
    private final Semaphore pending = new Semaphore(40);
    /** Che cosa si vede e da quando, per chi monta il video: millisecondi, tabulazione, didascalia. */
    private final List<String> timeline = new ArrayList<>();
    private volatile boolean recording = true;
    private ConnectionProfile uat;
    private ConnectionProfile prod;
    private FakeAiProvider fakeAi;
    private Stage search;

    private static final String QUESTION = "Which customers spend the most, and in which city?";
    /** Una colonna scritta male, per «Correggi con l'AI». */
    private static final String BROKEN = "SELECT nme, city, credit\nFROM customers\nORDER BY credit DESC;";

    private record Step(double delay, String caption, String shot, Runnable action) {}

    UiTour(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, Path shots, Path frames) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.shots = shots;
        this.frames = frames;
    }

    /** Prepara i passi e li esegue uno dopo l'altro. */
    void run() {
        Parent root = stage.getScene().getRoot();
        prepareData();
        stage.setWidth(1360);
        stage.setHeight(878);

        // Il video: circa settanta secondi, una didascalia per passo.
        step(0.2, "Start page: recent connections, scripts and favorites", null, () -> {
            expandNavigator(root);
            window.visibleHome().ifPresent(deer.client.app.shell.HomePage::refresh);
        });
        step(3.6, null, "home", () -> {});
        step(0.2, "Connect in one click and write SQL with autocompletion", null, this::openFromHome);
        step(1.2, null, null, () -> {
            resultsDivider(root, 0.34);
            type(editor(root), PART1, 24);
        });
        step(PART1.length() * 0.024 + 0.5, null, null, () -> editor(root).complete());
        step(2.6, null, "completion", () -> {
            closePopups();
            type(editor(root), PART2, 24);
        });
        step(PART2.length() * 0.024 + 0.6, "Run it: every column shows its type", null, () -> editor(root).runCurrent());
        step(3.4, null, "editor", () -> {});
        step(0.2, "A chart from the results, in the same drawer", null, this::chart);
        step(3.8, null, "chart", () -> {});
        step(0.2, "Mistakes are underlined as you type, before you run", null, () -> {
            ResultsView v = editor(root).mainResults();
            v.analysisPanels().setOpen(AnalysisPanels.Kind.CHART, false);
            resultsDivider(root, 0.34);
            SqlEditorTab tab = editor(root);
            tab.code().replaceText(SEMANTIC);
            tab.code().moveTo(tab.code().getText().indexOf("surname") + 3);
            tab.code().requestFocus();
        });
        step(1.8, null, null, () -> hover(editor(root), "surname"));
        step(2.6, null, "error", () -> {});
        step(0.2, "Execution plan as a tree", null, () -> {
            closePopups();
            SqlEditorTab tab = editor(root);
            tab.code().replaceText(QUERY);
            tab.code().moveTo(0);
            tab.explain(false);
        });
        step(3.4, null, "plan", () -> {});
        step(0.2, "Table data: filter from a cell, group, color rules", null,
                () -> window.openObject(profile, orders(), ObjectEditorTab.Page.DATA));
        step(2.4, null, null, () -> showCellMenu(root, 1, "status"));
        step(1.8, null, null, () -> {
            closePopups();
            ResultsView view = results(root);
            if (view != null) {
                view.setRowNumbersVisible(true);
                view.setColorRules(List.of(new deer.client.app.grid.ColorRule("amount",
                        deer.client.app.grid.CellFilter.Operator.GREATER, "150",
                        deer.client.app.grid.ColorRule.Color.GREEN)));
            }
            groupBy(root, "status");
        });
        step(2.2, null, "grid", () -> {
            showCellMenu(root, 1, "status");
            filterCell(root, "status = ");
            closePopups();
        });
        step(2.4, null, "filter", () -> {});
        step(0.2, "References of a row, virtual foreign keys included", null,
                () -> window.openObject(profile, customers(), ObjectEditorTab.Page.DATA));
        step(1.6, null, null, () -> references(root));
        step(2.8, null, "references", () -> {});
        step(0.2, "ER diagrams with notes and a saved layout", null, () -> window.openErDiagram(profile, null, null));
        step(2.4, null, null, () -> {
            var er = UiSmoke.findNode(root, deer.client.app.widgets.ErDiagramView.class);
            if (er == null) {
                problems.add("diagramma ER non trovato");
            } else {
                var note = er.addNote("Every order belongs to a customer");
                er.setNotes(List.of(note.at(note.x() + 40, note.y() + 150)));
                er.fit();
                er.zoomIn();
            }
        });
        step(2.0, null, "er", () -> {});
        step(0.2, "Production connections wear a red stripe and a PROD chip", null,
                () -> window.openEditor(prod, "SELECT id, name, city, credit\nFROM customers\nORDER BY name;", true));
        step(0.6, null, null, () -> resultsDivider(root, 0.34));
        step(3.2, null, "prod", () -> {});
        step(0.2, "Visual query builder: joins come from the keys", null, this::queryBuilder);
        step(3.8, null, "builder", () -> {});
        step(0.2, "Dashboards built from your own queries", null, this::dashboard);
        step(4.2, null, "dashboard", () -> {});
        step(0.2, "An AI chat that writes SQL and never runs it", null, () -> {
            closeDialogs();
            ai(root);
        });
        step(QUESTION.length() * 0.03 + 0.4, null, null, () -> send(window.aiDock().panel()));
        step(4.4, null, "ai", () -> {});
        step(0.2, "The answer goes to the editor, and you run it", null, () -> insertAnswer(root));
        step(2.0, null, null, () -> {
            SqlEditorTab tab = editor(root);
            tab.code().moveTo(tab.code().getLength() - 1);
            tab.runCurrent();
        });
        step(2.6, null, "ai-insert", () -> {});
        step(0.2, "Fix with AI: a failed query comes back as a diff", null, () -> {
            window.aiDock().hidePanel();
            SqlEditorTab tab = editor(root);
            tab.code().replaceText(BROKEN);
            tab.code().moveTo(BROKEN.indexOf("nme") + 3);
            tab.runCurrent();
        });
        step(2.0, null, null, () -> {
            if (!editor(root).ai().fixAvailable()) {
                problems.add("«Correggi con l'AI» non proposto");
            }
            editor(root).ai().fixError();
        });
        step(1.6, null, null, () -> fix(root).ifPresent(deer.client.app.ai.AiRequestDialog::send));
        step(1.8, null, null, () -> fix(root).ifPresent(d -> d.runAction(0)));
        step(2.4, null, "ai-fix", () -> {
            var ai = editor(root).ai();
            if (ai.suggestion().filter(deer.client.app.ai.AiSuggestion::isReady).isEmpty()) {
                problems.add("correzione dell'AI non arrivata");
                return;
            }
            ai.suggestion().get().accept();
            editor(root).code().moveTo(3);
            editor(root).runCurrent();
        });
        step(2.4, null, null, () -> {
            editor(root).code().replaceText(QUERY);
            editor(root).code().moveTo(0);
            editor(root).runCurrent();
        });
        step(0.2, "Search everywhere: objects, scripts, commands", null, () -> {
            window.aiDock().hidePanel();
            search = window.searchEverywhere();
            ((javafx.scene.control.TextField) search.getScene().getRoot().lookup(".text-field")).setText("customers");
        });
        step(3.2, null, "search", () -> {});
        step(0.2, "Light and dark theme", null, () -> {
            if (search != null) {
                search.close();
            }
            selectTab(root, editor(root));
            toggleTheme(root);
        });
        step(3.4, null, "theme", () -> {});

        // Fuori dal video: gli screenshot delle finestre, nel tema del giro.
        step(0.1, null, null, () -> {
            recording = false;
            toggleTheme(root);
            Platform.runLater(() -> window.editConnection(profile));
        });
        step(1.2, null, null, () -> selectTabInDialogs("SSH"));
        step(0.8, null, "connection-ssh", UiTour::closeDialogs);
        step(0.5, null, null, () -> deer.client.app.tools.DataTransferDialog.show(app, profile));
        step(0.8, null, null, () -> fireInDialogs(I18n.t("tools.tables.all")));
        step(0.6, null, "transfer", () -> {
            closeDialogs();
            SqlEditorTab tab = editor(root);
            selectTab(root, tab);
            tab.code().replaceText("UPDATE customers SET credit = credit + 5 WHERE city = 'London';");
            tab.code().moveTo(0);
            tab.runCurrent();
        });
        step(1.0, null, null, () -> deer.client.app.tools.TransactionDialog.show(app, profile));
        step(1.2, null, "transaction", UiTour::closeDialogs);
        step(0.5, null, null, () -> Platform.runLater(() -> fireMenu(root, I18n.t("menu.preferences"))));
        step(1.4, null, "preferences", UiTour::closeDialogs);
        step(0.5, null, null, () -> {});

        if (frames != null) {
            startRecorder();
        }
        next(0);
    }

    // ------------------------------------------------------------ dati del giro

    private static MetaNode orders() {
        return new MetaNode(MetaKind.TABLE, "orders", null, null, null, null, "", false);
    }

    private static MetaNode customers() {
        return new MetaNode(MetaKind.TABLE, "customers", null, null, null, null, "", false);
    }

    /**
     * Le connessioni UAT e PROD sullo stesso file di prova, uno script recente,
     * una query preferita, una chiave virtuale, una dashboard e il servizio AI
     * finto su 127.0.0.1: la pagina iniziale e i passi hanno qualcosa da mostrare.
     */
    private void prepareData() {
        try {
            uat = new ConnectionProfile("tour-uat", "Shop (staging)", profile.driverId(), "", 0, profile.database(),
                    "", "", Map.of(), Environment.UAT, profile.folder(), false, true, false, profile.options());
            prod = new ConnectionProfile("tour-prod", "Shop (production)", profile.driverId(), "", 0,
                    profile.database(), "", "", Map.of(), Environment.PROD, profile.folder(), false, true, false,
                    profile.options());
            app.connections().save(uat);
            app.connections().save(prod);
            // Un percorso relativo: la pagina iniziale mostra la cartella, e qui non deve comparire quella vera.
            app.updateSettings(app.settings().withRecentFiles(List.of("reports/monthly-report.sql",
                    "reports/stock-check.sql")));
            deer.client.app.editor.FavoritesUi.store(app).put(new deer.client.app.sqleditor.FavoriteQueries.Favorite(
                    null, "Best customers", "The ten customers with the most orders",
                    "SELECT * FROM totals ORDER BY total DESC LIMIT 10", profile.id()));
            deer.client.analysis.keys.VirtualKeyStore.open(app.platform().directories().data()).add(profile.id(),
                    new deer.client.analysis.keys.VirtualKey(null, "totals", List.of("name"), null, "customers",
                            List.of("name")));
            new deer.client.analysis.dashboard.DashboardStore(app.platform().directories().config())
                    .save(dashboardModel());
            fakeAi = new FakeAiProvider(true);
            deer.client.app.ai.AiSettings.save(app, new deer.client.ai.AiConfig(
                    deer.client.ai.AiProviderKind.OPENAI_COMPATIBLE, "fake-model", fakeAi.baseUrl(),
                    deer.client.ai.ProviderPreset.OLLAMA.id(), "", true, true));
            deer.client.app.ai.AiPrefs.saveChat(app, new deer.client.app.ai.AiPrefs.Chat(true, true));
        } catch (Exception e) {
            problems.add("dati del giro: " + e);
        }
        long now = System.currentTimeMillis();
        deer.client.app.shell.ShellSettings.current().update(p -> p.withUsed(prod.id(), now - 3_600_000L)
                .withUsed(uat.id(), now - 86_400_000L));
        window.connectionsChangedForTest();
    }

    private deer.client.analysis.dashboard.Dashboard dashboardModel() {
        String id = profile.id();
        var sql = deer.client.analysis.dashboard.Tile.Source.SQL;
        return deer.client.analysis.dashboard.Dashboard.of("Shop", 3, List.of(
                new Tile("n", "Orders", sql, id, "SELECT COUNT(*) FROM orders", Tile.Viz.NUMBER, 0, 0, 0, 1, 1,
                        0, 0, false, 0, 100, ""),
                new Tile("g", "Average credit", sql, id, "SELECT AVG(credit) FROM customers", Tile.Viz.GAUGE, 0, 1,
                        0, 1, 1, 0, 0, false, 0, 100, ""),
                new Tile("p", "Orders by status", sql, id, "SELECT status, COUNT(*) FROM orders"
                        + " GROUP BY status", Tile.Viz.PIE, 0, 2, 0, 1, 2, 1, 0, false, 0, 100,
                        ""),
                new Tile("b", "Best customers", sql, id, "SELECT name, total FROM totals ORDER BY total DESC LIMIT 6", Tile.Viz.BAR, 0, 0,
                        1, 1, 1, 1, 0, false, 0, 100, ""),
                new Tile("t", "Totals", sql, id, "SELECT name, total FROM totals ORDER BY total DESC", Tile.Viz.TABLE,
                        0, 1, 1, 1, 1, 0, 0, false, 0, 100, "")));
    }

    // ------------------------------------------------------------ passi

    /** Il clic sulla connessione nella pagina iniziale: si collega e apre un editor. */
    private void openFromHome() {
        var home = window.visibleHome().orElse(null);
        javafx.scene.control.ButtonBase tile = home == null ? null : home.lookupAll(".button").stream()
                .filter(javafx.scene.control.ButtonBase.class::isInstance)
                .map(javafx.scene.control.ButtonBase.class::cast)
                .filter(b -> b.getStyleClass().contains("home-conn")
                        && String.valueOf(b.getAccessibleText()).contains(profile.name()))
                .findFirst().orElse(null);
        if (tile == null) {
            problems.add("tessera della connessione non trovata");
            window.openEditor(profile, "", false);
        } else {
            tile.fire();
        }
    }

    private void chart() {
        // Il grafico vuole altezza: l'editor si stringe finché è aperto.
        resultsDivider(stage.getScene().getRoot(), 0.05);
        ResultsView v = editor(stage.getScene().getRoot()).mainResults();
        AnalysisPanels panels = v.analysisPanels();
        panels.setOpen(AnalysisPanels.Kind.CHART, true);
        panels.chart().configure(deer.client.app.grid.ChartKind.BAR, "name", List.of("total"),
                deer.client.db.Aggregation.SUM);
    }

    /** Il suggerimento dell'analisi, come al passaggio del mouse sulla parola. */
    private void hover(SqlEditorTab tab, String word) {
        int at = tab.code().getText().indexOf(word) + 2;
        var bounds = tab.code().getCharacterBoundsOnScreen(at, at + 1);
        if (bounds.isEmpty()) {
            problems.add("posizione di «" + word + "» non trovata");
            return;
        }
        var b = bounds.get();
        tab.code().fireEvent(org.fxmisc.richtext.event.MouseOverTextEvent.beginAt(
                new javafx.geometry.Point2D(b.getMinX(), b.getMaxY()), at));
    }

    /** Il pannello dei riferimenti sulla prima riga di clienti: ordini (chiave vera) e totali (virtuale). */
    private void references(Parent root) {
        ResultsView view = results(root);
        TableView<List<Object>> table = grid(root);
        if (view == null || table == null) {
            problems.add("dati di clienti non trovati");
            return;
        }
        int col = column(table, "name");
        table.requestFocus();
        table.getSelectionModel().clearAndSelect(0, table.getColumns().get(Math.max(col, 0)));
        view.features().showReferences(true);
        // Quando i conteggi arrivano, si apre la sezione degli ordini.
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1.0), e -> {
            var sections = view.features().referencesPanel().sections();
            if (!sections.isEmpty()) {
                sections.getFirst().setExpanded(true);
            }
        }));
        t.play();
    }

    private void queryBuilder() {
        window.openQueryBuilder(profile);
        Tab t = window.editorTabs().getSelectionModel().getSelectedItem();
        var view = t == null ? null : UiSmoke.findNode(t.getContent(), deer.client.app.features.QueryBuilderView.class);
        if (view == null) {
            problems.add("costruttore di query non aperto");
            return;
        }
        view.addTable(customers(), new javafx.geometry.Point2D(40, 40))
                .thenCompose(x -> view.addTable(orders(), new javafx.geometry.Point2D(380, 90)))
                .thenCompose(x -> view.loadSql("SELECT c.name, c.city, COUNT(*) AS orders FROM customers c"
                        + " JOIN orders o ON o.customer_id = c.id GROUP BY c.name, c.city ORDER BY orders DESC"))
                .whenComplete((x, e) -> {
                    if (e != null) {
                        Platform.runLater(() -> problems.add("costruttore: " + e));
                    }
                });
    }

    private void dashboard() {
        // Una finestra principale in ordine sotto la dashboard: solo l'editor, con i suoi risultati.
        Parent root = stage.getScene().getRoot();
        SqlEditorTab main = editor(root);
        window.editorTabs().getTabs().removeIf(t -> t != main);
        selectTab(root, main);
        selectLeft(root, I18n.t("editor.results"));
        List<Window> before = List.copyOf(Window.getWindows());
        deer.client.app.insight.DashboardWindow.show(app, profile);
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!before.contains(w) && w instanceof Stage s) {
                s.setX(stage.getX() + 150);
                s.setY(stage.getY() + 95);
                s.setWidth(1000);
                s.setHeight(500);
            }
        }
    }

    private void ai(Parent root) {
        selectTab(root, editor(root));
        selectLeft(root, I18n.t("editor.results"));
        var dock = window.aiDock();
        dock.show();
        var panel = dock.panel();
        panel.selectConnection(profile);
        // L'editor si svuota: si vede bene la query dell'assistente quando ci arriva.
        editor(root).code().clear();
        Timeline typing = new Timeline();
        for (int i = 1; i <= QUESTION.length(); i++) {
            String text = QUESTION.substring(0, i);
            typing.getKeyFrames().add(new KeyFrame(Duration.millis(i * 30.0), e -> {
                panel.input().setText(text);
                panel.input().positionCaret(text.length());
            }));
        }
        typing.play();
    }

    /** L'ultima finestra di «Correggi con l'AI»; se manca, il giro lo dice. */
    private Optional<deer.client.app.ai.AiRequestDialog> fix(Parent root) {
        var dialog = editor(root).ai().fixDialog();
        if (dialog.isEmpty()) {
            problems.add("finestra della correzione non aperta");
        }
        return dialog;
    }

    /** Il clic su «Inserisci nell'editor» sotto la risposta: la query entra, e non parte. */
    private void insertAnswer(Parent root) {
        root.lookupAll(".button").stream().filter(n -> n instanceof javafx.scene.control.Button b
                && I18n.t("ai.chat.insert").equals(b.getText())).findFirst().ifPresentOrElse(
                        n -> ((javafx.scene.control.Button) n).fire(),
                        () -> problems.add("risposta dell'assistente senza «Inserisci nell'editor»"));
    }

    private void send(deer.client.app.ai.AiChatPanel panel) {
        // La conversazione può arrivare dopo l'apertura del pannello: si ritenta finché la domanda parte.
        Timeline[] send = new Timeline[1];
        send[0] = new Timeline(new KeyFrame(Duration.millis(150), e -> {
            panel.send();
            if (panel.input().getText().isEmpty()) {
                send[0].stop();
            }
        }));
        send[0].setCycleCount(20);
        send[0].play();
    }

    private void step(double wait, String newCaption, String shot, Runnable action) {
        steps.add(new Step(wait, newCaption, shot, action));
    }

    private void next(int i) {
        if (i == steps.size()) {
            Platform.runLater(this::done);
            return;
        }
        Step s = steps.get(i);
        PauseTransition p = new PauseTransition(Duration.seconds(s.delay()));
        p.setOnFinished(e -> {
            if (s.caption() != null) {
                timeline.add(millis() + "\t" + s.caption());
            }
            if (s.shot() != null) {
                write(compose(SHOT_SCALE), shots.resolve(s.shot() + ".png"), () -> { });
                System.out.println("TOUR screenshot " + s.shot());
            }
            try {
                s.action().run();
            } catch (RuntimeException ex) {
                problems.add("passo " + i + ": " + ex);
            }
            next(i + 1);
        });
        p.play();
    }

    private void done() {
        if (fakeAi != null) {
            fakeAi.close();
        }
        app.sessions().session(profile.id()).ifPresent(sess -> {
            try {
                sess.rollback().get();
            } catch (Exception e) {
                problems.add("rollback: " + e);
            }
        });
        if (frames != null) {
            try {
                Files.write(frames.resolve("timeline.tsv"), timeline);
            } catch (IOException e) {
                problems.add("tempi del video: " + e);
            }
        }
        writer.shutdown();
        try {
            writer.awaitTermination(2, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        System.out.println("TOUR fotogrammi=" + frame + " problemi=" + problems);
        boolean closed = window.close();
        app.close();
        UiSmoke.reportJdbc();
        System.out.println("SMOKE chiusura=" + closed + " esito=" + (problems.isEmpty() && closed ? "OK" : "FALLITO"));
        Platform.exit();
        System.exit(problems.isEmpty() && closed ? 0 : 1);
    }

    // ------------------------------------------------------------ registrazione

    private void startRecorder() {
        started = System.nanoTime();
        new AnimationTimer() {
            private long last;

            @Override
            public void handle(long now) {
                // Se il disco resta indietro si salta un fotogramma: i tempi sono nel nome.
                if (!recording || now - last < FRAME_NANOS || !pending.tryAcquire()) {
                    return;
                }
                last = now;
                long at = millis();
                BufferedImage img = compose(FRAME_SCALE);
                frame++;
                write(img, frames.resolve(String.format("f%06d.jpg", at)), pending::release);
            }
        }.start();
    }

    private long millis() {
        return (System.nanoTime() - started) / 1_000_000;
    }

    /**
     * L'immagine della finestra principale con sopra i menu, i suggerimenti e
     * le finestre aperte, ognuno nella sua posizione sullo schermo.
     */
    private BufferedImage compose(double scale) {
        Scene main = stage.getScene();
        BufferedImage out = image(main, scale);
        Graphics2D g = out.createGraphics();
        double ox = stage.getX() + main.getX();
        double oy = stage.getY() + main.getY();
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w == stage || !w.isShowing() || w.getScene() == null) {
                continue;
            }
            // I menu e i suggerimenti hanno lo sfondo trasparente: si fotografa la radice, non la scena bianca.
            boolean framed = w instanceof Stage s && s.getStyle() != javafx.stage.StageStyle.UNDECORATED;
            BufferedImage over = framed ? image(w.getScene(), scale) : transparent(w, scale);
            var shift = framed ? new javafx.geometry.BoundingBox(0, 0, 0, 0)
                    : w.getScene().getRoot().getBoundsInParent();
            int x = (int) Math.round((w.getX() + w.getScene().getX() + shift.getMinX() - ox) * scale);
            int y = (int) Math.round((w.getY() + w.getScene().getY() + shift.getMinY() - oy) * scale);
            if (framed && w instanceof Stage st) {
                // Una finestra vera: la barra del titolo, un'ombra leggera e un bordo, come sullo schermo.
                int bar = px(30, scale);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(new Color(0, 0, 0, 60));
                g.fillRoundRect(x - px(2, scale), y - bar + px(4, scale), over.getWidth() + px(4, scale),
                        over.getHeight() + bar + px(4, scale), px(12, scale), px(12, scale));
                boolean dark = app.settings().theme().equals("dark");
                g.setColor(dark ? new Color(56, 58, 64) : new Color(232, 234, 238));
                g.fillRect(x, y - bar, over.getWidth(), bar);
                Color[] lights = {new Color(255, 95, 87), new Color(254, 188, 46), new Color(40, 200, 64)};
                for (int i = 0; i < 3; i++) {
                    g.setColor(lights[i]);
                    g.fillOval(x + px(12 + i * 20, scale), y - bar + px(9, scale), px(12, scale), px(12, scale));
                }
                String title = st.getTitle() == null ? "" : st.getTitle();
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, px(13, scale)));
                g.setColor(dark ? new Color(220, 222, 228) : new Color(60, 64, 72));
                int tw = g.getFontMetrics().stringWidth(title);
                g.drawString(title, x + (over.getWidth() - tw) / 2, y - bar + px(20, scale));
                g.drawImage(over, x, y, null);
                y -= bar;
                g.setColor(new Color(0, 0, 0, 80));
                g.drawRect(x - 1, y - 1, over.getWidth() + 1, over.getHeight() + bar + 1);
            } else {
                g.drawImage(over, x, y, null);
            }
        }
        g.dispose();
        return out;
    }

    private static int px(int points, double scale) {
        return (int) Math.round(points * scale);
    }

    private static BufferedImage transparent(Window w, double scale) {
        return image(w.getScene().getRoot(), javafx.scene.paint.Color.TRANSPARENT, scale, BufferedImage.TYPE_INT_ARGB,
                null);
    }

    private static BufferedImage image(Scene scene, double scale) {
        return image(scene.getRoot(), scene.getFill(), scale, BufferedImage.TYPE_INT_RGB,
                new javafx.geometry.Rectangle2D(0, 0, scene.getWidth() * scale, scene.getHeight() * scale));
    }

    private static BufferedImage image(Node node, javafx.scene.paint.Paint fill, double scale, int type,
            javafx.geometry.Rectangle2D viewport) {
        javafx.scene.SnapshotParameters params = new javafx.scene.SnapshotParameters();
        params.setFill(fill);
        params.setViewport(viewport);
        params.setTransform(javafx.scene.transform.Transform.scale(scale, scale));
        WritableImage img = node.snapshot(params, null);
        int w = (int) img.getWidth();
        int h = (int) img.getHeight();
        int[] argb = new int[w * h];
        img.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w);
        BufferedImage out = new BufferedImage(w, h, type);
        out.setRGB(0, 0, w, h, argb, 0, w);
        return out;
    }

    private void write(BufferedImage img, Path path, Runnable then) {
        writer.submit(() -> {
            try {
                Files.createDirectories(path.getParent());
                if (path.toString().endsWith(".jpg")) {
                    jpeg(img, path);
                } else {
                    ImageIO.write(img, "png", path.toFile());
                }
            } catch (IOException e) {
                Platform.runLater(() -> problems.add("immagine " + path.getFileName() + ": " + e));
            } finally {
                then.run();
            }
        });
    }

    /** Un fotogramma quasi senza perdita: il PNG, a questa misura, non sta dietro alla registrazione. */
    private static void jpeg(BufferedImage img, Path path) throws IOException {
        var encoder = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var out = ImageIO.createImageOutputStream(path.toFile())) {
            var param = encoder.getDefaultWriteParam();
            param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.96f);
            encoder.setOutput(out);
            encoder.write(null, new javax.imageio.IIOImage(img, null, null), param);
        } finally {
            encoder.dispose();
        }
    }

    // ------------------------------------------------------------ azioni

    private static void type(SqlEditorTab tab, String text, int millis) {
        tab.code().requestFocus();
        Timeline t = new Timeline();
        for (int i = 0; i < text.length(); i++) {
            String ch = String.valueOf(text.charAt(i));
            t.getKeyFrames().add(new KeyFrame(Duration.millis((i + 1) * (double) millis),
                    e -> tab.code().insertText(tab.code().getCaretPosition(), ch)));
        }
        t.play();
    }

    private void expandNavigator(Parent root) {
        @SuppressWarnings("unchecked")
        var tree = (javafx.scene.control.TreeView<deer.client.app.navigator.NavValue>) root.lookup(".tree-view");
        if (tree == null) {
            return;
        }
        for (var folder : tree.getRoot().getChildren()) {
            folder.setExpanded(true);
            for (var conn : folder.getChildren()) {
                if (conn.getValue() instanceof deer.client.app.navigator.NavValue.Connection c
                        && c.profile().id().equals(profile.id())) {
                    conn.setExpanded(true);
                    tree.getSelectionModel().select(conn);
                }
            }
        }
        // Le tabelle si caricano dopo la connessione: si aprono appena arrivano.
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1.5), e -> {
            for (var folder : tree.getRoot().getChildren()) {
                for (var conn : folder.getChildren()) {
                    if (!conn.isExpanded()) {
                        continue;
                    }
                    for (var child : conn.getChildren()) {
                        child.setExpanded(true);
                    }
                }
            }
        }));
        t.play();
    }

    private SqlEditorTab editor(Parent root) {
        for (Node n : root.lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e) {
                    return e;
                }
            }
        }
        throw new IllegalStateException("nessun editor SQL aperto");
    }

    private static void selectTab(Parent root, Tab tab) {
        for (Node n : root.lookupAll(".tab-pane")) {
            TabPane tp = (TabPane) n;
            if (tp.getTabs().contains(tab)) {
                tp.getSelectionModel().select(tab);
            }
        }
    }

    private static ResultsView results(Parent root) {
        for (Node n : root.lookupAll(".tab-pane")) {
            Tab t = ((TabPane) n).getSelectionModel().getSelectedItem();
            if (t instanceof ObjectEditorTab o) {
                return UiSmoke.findNode(o.getContent(), ResultsView.class);
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static TableView<List<Object>> grid(Parent root) {
        ResultsView view = results(root);
        return view == null ? null : (TableView<List<Object>>) view.lookup(".table-view");
    }

    private static int column(TableView<List<Object>> table, String name) {
        for (int i = 0; i < table.getColumns().size(); i++) {
            var col = table.getColumns().get(i);
            String text = col.getText();
            if (col.getGraphic() instanceof javafx.scene.control.Label l) {
                text = l.getText();
            }
            if (name.equals(text)) {
                return i;
            }
        }
        return -1;
    }

    private void showCellMenu(Parent root, int row, String columnName) {
        TableView<List<Object>> table = grid(root);
        if (table == null) {
            problems.add("griglia dei dati non trovata");
            return;
        }
        int col = column(table, columnName);
        if (col < 0) {
            problems.add("colonna " + columnName + " non trovata");
            return;
        }
        table.requestFocus();
        table.getSelectionModel().clearAndSelect(row, table.getColumns().get(col));
        table.getFocusModel().focus(row, table.getColumns().get(col));
        Node cell = table.lookupAll(".table-cell").stream()
                .filter(c -> c instanceof javafx.scene.control.TableCell<?, ?> tc && tc.getIndex() == row
                        && tc.getTableColumn() == table.getColumns().get(col))
                .findFirst().orElse(table);
        ContextMenu menu = table.getContextMenu();
        if (menu != null) {
            // Il menu è lungo: si apre in alto, perché entri tutto nella finestra.
            var at = cell.localToScreen(cell.getBoundsInLocal());
            double top = stage.getY() + stage.getScene().getY() + 70;
            menu.show(cell, at.getMinX() + 20, Math.min(at.getMaxY() - 4, top));
        }
    }

    private void filterCell(Parent root, String prefix) {
        TableView<List<Object>> table = grid(root);
        ContextMenu menu = table == null ? null : table.getContextMenu();
        if (menu == null) {
            problems.add("menu della cella non trovato");
            return;
        }
        // La voce del filtro sta nel sottomenu «Filtra», costruito quando il menu si è aperto.
        MenuItem item = findItem(menu.getItems(), prefix);
        if (item == null) {
            problems.add("voce di filtro «" + prefix + "» non trovata");
            return;
        }
        item.fire();
    }

    private void groupBy(Parent root, String columnName) {
        TableView<List<Object>> table = grid(root);
        int col = table == null ? -1 : column(table, columnName);
        if (col < 0) {
            problems.add("raggruppamento: colonna non trovata");
            return;
        }
        javafx.scene.Node view = table;
        while (view != null && !(view instanceof deer.client.app.editor.ResultsView)) {
            view = view.getParent();
        }
        // Il menu dell'intestazione nasce quando si chiede.
        ContextMenu header = view instanceof deer.client.app.editor.ResultsView results
                ? results.columnMenu(table.getColumns().get(col)) : null;
        MenuItem item = header == null ? null : findItem(header.getItems(), I18n.t("grid.group.byColumn"));
        if (item == null) {
            problems.add("raggruppamento: voce non trovata");
            return;
        }
        item.fire();
    }

    private static MenuItem findItem(List<MenuItem> items, String prefix) {
        for (MenuItem i : items) {
            if (i instanceof Menu m) {
                MenuItem found = findItem(m.getItems(), prefix);
                if (found != null) {
                    return found;
                }
            } else if (i.getText() != null && i.getText().startsWith(prefix)) {
                return i;
            }
        }
        return null;
    }

    private static void fireMenu(Parent root, String text) {
        MenuBar bar = (MenuBar) root.lookup(".menu-bar");
        MenuItem item = bar == null ? null : findItem(new ArrayList<>(bar.getMenus()), text);
        if (item != null) {
            item.fire();
        }
    }

    /** Più spazio ai risultati: l'editor ha poche righe. */
    private static void resultsDivider(Parent root, double position) {
        for (Node n : root.lookupAll(".sql-results-split")) {
            if (n instanceof javafx.scene.control.SplitPane sp && sp.isVisible()) {
                sp.setDividerPositions(position);
            }
        }
    }

    private static void selectLeft(Parent root, String text) {
        for (Node n : root.lookupAll(".tab-pane")) {
            TabPane tp = (TabPane) n;
            tp.getTabs().stream().filter(t -> text.equals(t.getText())).findFirst()
                    .ifPresent(t -> tp.getSelectionModel().select(t));
        }
    }

    private void toggleTheme(Parent root) {
        fireMenu(root, app.settings().theme().equals("dark") ? I18n.t("menu.themeLight") : I18n.t("menu.themeDark"));
    }

    private static void fireInDialogs(String text) {
        for (Window w : Window.getWindows()) {
            if (w instanceof Stage s && w.isShowing() && s.getOwner() != null && s.getScene() != null) {
                s.getScene().getRoot().lookupAll(".button").stream()
                        .filter(n -> n instanceof javafx.scene.control.Button b && text.equals(b.getText()))
                        .findFirst().ifPresent(n -> ((javafx.scene.control.Button) n).fire());
            }
        }
    }

    private static void selectTabInDialogs(String text) {
        for (Window w : Window.getWindows()) {
            if (w instanceof Stage s && w.isShowing() && s.getOwner() != null && s.getScene() != null) {
                for (Node n : s.getScene().getRoot().lookupAll(".tab-pane")) {
                    TabPane tp = (TabPane) n;
                    tp.getTabs().stream().filter(t -> text.equals(t.getText())).findFirst()
                            .ifPresent(t -> tp.getSelectionModel().select(t));
                }
            }
        }
    }

    private static void closePopups() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w instanceof javafx.stage.PopupWindow p && p.isShowing()) {
                p.hide();
            }
        }
    }

    /** Chiude le finestre aperte sopra la principale, con Annulla dove c'è. */
    private static void closeDialogs() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!(w instanceof Stage s) || !w.isShowing() || s.getOwner() == null) {
                continue;
            }
            if (s.getScene() != null && s.getScene().getRoot() instanceof DialogPane pane) {
                Node cancel = pane.lookupButton(ButtonType.CANCEL);
                if (cancel == null) {
                    cancel = pane.lookupButton(ButtonType.CLOSE);
                }
                if (cancel instanceof javafx.scene.control.Button b) {
                    b.fire();
                    continue;
                }
            }
            s.close();
        }
    }
}
