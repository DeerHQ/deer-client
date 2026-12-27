package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.QueryBuilderView;
import deer.client.app.help.Help;
import deer.client.app.help.HelpTopic;
import deer.client.app.shell.GuidedTour;
import deer.client.core.ConnectionProfile;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * I giri guidati delle funzioni grandi: dashboard personali, confronto dei
 * dati e costruttore di query. Usano lo stesso meccanismo
 * del giro iniziale ({@link GuidedTour}): aprono la finestra o il pannello
 * della funzione e ne indicano le parti una alla volta. Si aprono da
 * Aiuto › Giri guidati e dalla finestra dell'aiuto.
 */
final class HelpTours {
    private HelpTours() {}

    /** I giri, in ordine, per la finestra dell'aiuto. */
    static List<Help.Tour> list(MainWindow w) {
        return List.of(new Help.Tour(I18n.t("help.tour.main"), w::startTour, HelpTopic.WINDOW),
                new Help.Tour(I18n.t("help.tour.dashboards"), () -> dashboards(w), HelpTopic.DASHBOARDS),
                new Help.Tour(I18n.t("help.tour.dataCompare"), () -> dataCompare(w), HelpTopic.DATA_COMPARE),
                new Help.Tour(I18n.t("help.tour.builder"), () -> queryBuilder(w), HelpTopic.QUERY_BUILDER));
    }

    /**
     * Il sottomenu Aiuto › Giri guidati; ogni giro va anche nella tavolozza dei comandi.
     *
     * @param first la voce del giro iniziale, che è un comando della finestra principale
     */
    static Menu menu(MainWindow w, MenuItem first) {
        Menu menu = new Menu(I18n.t("help.tours"), null, first);
        for (Help.Tour t : list(w).stream().skip(1).toList()) {
            MenuItem item = new MenuItem(t.title());
            item.setOnAction(e -> t.start().run());
            menu.getItems().add(item);
            w.palette().register(I18n.t("help.tours") + " › " + t.title(), t.start());
        }
        return menu;
    }

    // ------------------------------------------------------------------ giri

    /** Le dashboard personali: si apre la finestra sulla connessione scelta, se c'è. */
    static void dashboards(MainWindow w) {
        deer.client.app.insight.DashboardWindow.show(w.app(), profile(w).orElse(null));
        startOn(I18n.t("dash.title"), stage -> GuidedTour.start(stage, List.of(
                step("tour.dash.welcome", null),
                step("tour.dash.choose", () -> byAccessible(stage, I18n.t("dash.choose"))),
                step("tour.dash.edit", () -> byText(stage, I18n.t("dash.editMode"))),
                step("tour.dash.add", () -> byText(stage, I18n.t("dash.addTile"))),
                step("tour.dash.grid", () -> stage.getScene().getRoot().lookup(".dashboard-grid")),
                step("tour.dash.save", () -> byText(stage, I18n.t("dash.export"))),
                step("tour.featureEnd", null)), null));
    }

    /** Il confronto dei dati, aperto sulla connessione scelta. */
    static void dataCompare(MainWindow w) {
        Optional<ConnectionProfile> p = profile(w);
        if (p.isEmpty()) {
            Fx.info(I18n.t("help.tour.dataCompare"), I18n.t("tools.chooseConnection"));
            return;
        }
        Stage stage = deer.client.app.tools.DataCompareDialog.show(w.app(), p.get(),
                (target, sql) -> w.openEditor(target, sql, false)).stage();
        later(() -> GuidedTour.start(stage, List.of(
                step("tour.cmp.welcome", null),
                step("tour.cmp.left", () -> byText(stage, I18n.t("datacompare.left"))),
                step("tour.cmp.right", () -> byText(stage, I18n.t("datacompare.right"))),
                step("tour.cmp.keys", () -> first(stage, TextField.class, f -> I18n.t("datacompare.keysPrompt")
                        .equals(f.getPromptText()))),
                step("tour.cmp.run", () -> byText(stage, I18n.t("datacompare.run"))),
                step("tour.cmp.result", () -> first(stage, TableView.class, t -> true)),
                step("tour.featureEnd", null)), null));
    }

    /** Il costruttore di query, in una scheda nuova sulla connessione scelta. */
    static void queryBuilder(MainWindow w) {
        Optional<ConnectionProfile> p = profile(w);
        if (p.isEmpty()) {
            Fx.info(I18n.t("help.tour.builder"), I18n.t("tools.chooseConnection"));
            return;
        }
        w.openQueryBuilder(p.get());
        Supplier<QueryBuilderView> view = () -> {
            Tab t = w.selectedTab();
            return t != null && t.getContent() instanceof QueryBuilderView q ? q : null;
        };
        Stage stage = w.stage();
        later(() -> GuidedTour.start(stage, List.of(
                step("tour.builder.welcome", null),
                step("tour.builder.tables", () -> within(view.get(), ListView.class)),
                step("tour.builder.canvas", () -> view.get() == null ? null
                        : view.get().lookup(".query-builder-canvas")),
                step("tour.builder.parts", () -> within(view.get(), TabPane.class)),
                step("tour.builder.sql", () -> within(view.get(), TextArea.class)),
                step("tour.featureEnd", null)), null));
    }

    // ------------------------------------------------------------------ aiuti

    private static GuidedTour.Step step(String key, Supplier<Node> target) {
        return new GuidedTour.Step(I18n.t(key), I18n.t(key + "Text"), null, target == null ? () -> null : target);
    }

    /** La connessione del giro: quella scelta nel navigator, dell'editor attivo o la prima. */
    private static Optional<ConnectionProfile> profile(MainWindow w) {
        return w.navigatorPane().selectedProfile()
                .or(() -> w.currentEditor().flatMap(SqlEditorTab::profile))
                .or(() -> w.app().connections().all().stream().findFirst());
    }

    private static void later(Runnable r) {
        // La finestra appena aperta fa il layout al prossimo giro: il giro incornicia dopo.
        Platform.runLater(() -> Platform.runLater(r));
    }

    /** Il giro sulla finestra col titolo dato, appena c'è. */
    private static void startOn(String title, Consumer<Stage> start) {
        later(() -> Window.getWindows().stream()
                .filter(x -> x instanceof Stage s && title.equals(s.getTitle()) && s.isShowing())
                .map(x -> (Stage) x).reduce((a, b) -> b).ifPresent(start));
    }

    private static Node byText(Stage stage, String text) {
        return stage.getScene() == null ? null : byText(stage.getScene().getRoot(), text);
    }

    private static Node byText(Node root, String text) {
        if (root == null) {
            return null;
        }
        for (Node n : root.lookupAll("*")) {
            if ((n instanceof Labeled l && text.equals(l.getText()) || n instanceof TitledPane t && text.equals(t.getText()))
                    && shown(n)) {
                return n;
            }
        }
        return null;
    }

    private static Node byAccessible(Stage stage, String text) {
        for (Node n : stage.getScene().getRoot().lookupAll("*")) {
            if (text.equals(n.getAccessibleText()) && shown(n)) {
                return n;
            }
        }
        return null;
    }

    private static <T extends Node> Node first(Stage stage, Class<T> type, java.util.function.Predicate<T> test) {
        for (Node n : stage.getScene().getRoot().lookupAll("*")) {
            if (type.isInstance(n) && shown(n) && test.test(type.cast(n))) {
                return n;
            }
        }
        return null;
    }

    private static Node within(Parent root, Class<? extends Node> type) {
        if (root == null) {
            return null;
        }
        for (Node n : root.lookupAll("*")) {
            if (type.isInstance(n) && shown(n)) {
                return n;
            }
        }
        return null;
    }

    /** Vero se il nodo si vede davvero: lui e tutti i contenitori sopra di lui. */
    private static boolean shown(Node n) {
        for (Node x = n; x != null; x = x.getParent()) {
            if (!x.isVisible()) {
                return false;
            }
        }
        return n.getLayoutBounds().getWidth() > 1 && n.getLayoutBounds().getHeight() > 1;
    }

    private static Node orElse(Node a, Node b) {
        return a != null ? a : b;
    }
}
