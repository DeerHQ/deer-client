package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.help.Help;
import deer.client.app.help.HelpTopic;
import deer.client.app.help.HelpWindow;
import deer.client.app.help.Manual;
import deer.client.app.shell.GuidedTour;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Il modo «aiuto» di {@link UiSmoke}: l'aiuto in linea sulla finestra vera.
 * F1 dal navigator e dall'editor apre la sezione giusta; la ricerca trova le
 * funzioni per parola; il «?» di un dialogo modale (le preferenze), di un
 * avviso d'errore e delle finestre degli strumenti porta alla sua pagina; i
 * quattro giri guidati delle funzioni grandi incorniciano parti vere; con
 * l'interfaccia in inglese l'aiuto avvisa che il manuale è in italiano. Ogni
 * passo stampa una riga SMOKE; i più visibili salvano uno screenshot accanto
 * a {@code png}.
 */
final class AiutoSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private Stage dialog;

    /** Un passo: l'azione, poi l'attesa (o la condizione da aspettare, al massimo 15 secondi). */
    private record Step(String name, Runnable action, double pause, BooleanSupplier until) {}

    AiutoSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        step("f1-navigator", this::f1Navigator, 1.2);
        step("f1-navigator-verifica", this::f1NavigatorCheck, 0.2);
        step("ricerca", this::search, 0.6);
        step("ricerca-verifica", this::searchCheck, 0.6);
        step("ricerca-invio", this::searchEnter, 0.2);
        step("f1-editor", this::f1Editor, 1.5);
        step("f1-editor-tasto", this::f1EditorKey, 1.0);
        step("f1-editor-verifica", this::f1EditorCheck, 0.2);
        step("dialogo", this::preferences, 2.6);
        step("giro-dopo-dialogo", () -> {
            GuidedTour tour = GuidedTour.running();
            check(tour != null, "giro non avviato alla chiusura del dialogo");
            if (tour != null) {
                tour.end();
            }
        }, 0.3);
        step("errore", this::error, 1.6);
        step("giro-confronto", () -> HelpTours.dataCompare(window), 0, () -> GuidedTour.running() != null);
        step("giro-confronto-verifica", () -> tourCheck("confronto", 7, 1, 5, this::dataCompareStage), 0, () -> tourChecked);
        step("giro-confronto-aiuto", this::dataCompareHelp, 1.0);
        step("giro-dashboard", () -> HelpTours.dashboards(window), 0, () -> GuidedTour.running() != null);
        step("giro-dashboard-verifica", () -> tourCheck("dashboard", 7, 1, 5, this::dashboardStage), 0, () -> tourChecked);
        step("giro-dashboard-aiuto", this::dashboardHelp, 0.6);
        // Un giro anche con il tema scuro.
        step("tema-scuro", () -> theme("dark"), 0.3);
        step("giro-costruttore", () -> HelpTours.queryBuilder(window), 0, () -> GuidedTour.running() != null);
        step("giro-costruttore-verifica", () -> tourCheck("costruttore", 6, 1, 4, () -> stage), 0, () -> tourChecked);
        step("tema-chiaro", () -> theme("light"), 0.3);
        step("pannelli", this::panels, 0.2);
        step("inglese", this::english, 1.2);
        step("inglese-verifica", this::englishCheck, 0.2);
        next(0);
    }

    // ------------------------------------------------------------------ passi

    private void f1Navigator() {
        window.selectLeft(0);
        Node tree = window.navigatorPane().lookup(".tree-view");
        check(tree != null, "albero del navigator assente");
        if (tree != null) {
            tree.requestFocus();
            press(KeyCode.F1, tree);
        }
    }

    private void f1NavigatorCheck() {
        HelpWindow h = HelpWindow.current();
        check(h != null, "F1 dal navigator non apre l'aiuto");
        if (h == null) {
            return;
        }
        check(at(h, HelpTopic.NAVIGATOR), "F1 dal navigator: " + h.section().title());
        check(h.headingVisible(), "il titolo della sezione non è nella pagina visibile");
        UiSmoke.snapshot(h.stage(), base + "-aiuto-navigator.png");
        System.out.println("SMOKE aiuto f1-navigator: sezione=«" + h.section().title() + "» sezioni="
                + h.manual().sections().size());
    }

    private void search() {
        HelpWindow h = HelpWindow.current();
        if (h != null) {
            // In italiano due parole che non sono il titolo; nelle altre lingue le parole del titolo tradotto.
            h.searchField().setText(h.manual().language().equals("it") ? "confronto dati"
                    : h.manual().of(HelpTopic.DATA_COMPARE).title());
        }
    }

    private void searchCheck() {
        HelpWindow h = HelpWindow.current();
        if (h == null) {
            fail("aiuto chiuso prima della ricerca");
            return;
        }
        List<String> titles = h.hits().stream().map(x -> x.section().title()).toList();
        check(h.hits().stream().limit(3).anyMatch(x -> x.section() == h.manual().of(HelpTopic.DATA_COMPARE)),
                "la ricerca «" + h.searchField().getText() + "» non trova il confronto dei dati: " + titles);
        UiSmoke.snapshot(h.stage(), base + "-aiuto-ricerca.png");
        System.out.println("SMOKE aiuto ricerca: risultati=" + titles.size() + " primi="
                + titles.subList(0, Math.min(3, titles.size())));
        press(KeyCode.ENTER, h.searchField());
    }

    private void searchEnter() {
        HelpWindow h = HelpWindow.current();
        if (h == null) {
            return;
        }
        String first = h.hits().isEmpty() ? "" : h.hits().getFirst().section().title();
        check(h.section().title().equals(first), "Invio non apre il primo risultato: " + h.section().title());
        check(h.headingVisible(), "Invio: il titolo del risultato non è visibile");
        UiSmoke.snapshot(h.stage(), base + "-aiuto-risultato.png");
        h.stage().close();
    }

    private void f1Editor() {
        window.openEditor(profile, "SELECT * FROM clienti", false);
    }

    private void f1EditorKey() {
        SqlEditorTab tab = window.currentEditor().orElse(null);
        check(tab != null, "editor non aperto");
        if (tab != null) {
            stage.requestFocus();
            tab.code().requestFocus();
            press(KeyCode.F1, tab.code());
        }
    }

    private void f1EditorCheck() {
        HelpWindow h = HelpWindow.current();
        check(h != null && at(h, HelpTopic.RUN),
                "F1 dall'editor: " + (h == null ? "nessun aiuto" : h.section().title()));
        Node context = stage.getScene().getRoot().lookup(".help-context-button");
        check(context != null, "la barra di stato non ha il «?»");
        if (h != null) {
            System.out.println("SMOKE aiuto f1-editor: sezione=«" + h.section().title() + "» barra-di-stato="
                    + (context != null));
            h.stage().close();
        }
    }

    private void preferences() {
        // La finestra è modale: si prova dal ciclo annidato e poi si chiude.
        later(1.0, () -> {
            try {
                dialog = windowTitled(I18n.t("prefs.title"));
                check(dialog != null, "preferenze non aperte");
                if (dialog == null) {
                    return;
                }
                Button help = (Button) dialog.getScene().getRoot().lookup(".help-button");
                check(help != null, "le preferenze non hanno il pulsante «?»");
                if (help != null) {
                    help.fire();
                }
            } catch (RuntimeException ex) {
                fail("preferenze: " + ex);
            }
        });
        later(1.8, () -> {
            try {
                HelpWindow h = HelpWindow.current();
                check(h != null && at(h, HelpTopic.THEME_LANGUAGE),
                        "«?» delle preferenze: " + (h == null ? "nessun aiuto" : h.section().title()));
                check(h != null && h.stage().getOwner() == dialog,
                        "l'aiuto chiesto da un dialogo modale non gli appartiene: resterebbe bloccato");
                if (dialog != null) {
                    UiSmoke.snapshot(dialog, base + "-aiuto-dialogo.png");
                }
                if (h != null) {
                    UiSmoke.snapshot(h.stage(), base + "-aiuto-preferenze.png");
                    System.out.println("SMOKE aiuto dialogo: sezione=«" + h.section().title() + "»");
                    javafx.scene.control.MenuButton menu = (javafx.scene.control.MenuButton)
                            h.stage().getScene().getRoot().lookup(".menu-button");
                    menu.getItems().getFirst().fire();
                }
            } catch (RuntimeException ex) {
                fail("preferenze: " + ex);
            } finally {
                Platform.runLater(() -> {
                    if (dialog != null) {
                        check(dialog.isShowing() && GuidedTour.running() == null, "giro dietro al dialogo");
                        dialog.close();
                    }
                });
            }
        });
        Platform.runLater(window::preferences);
    }

    private void error() {
        later(0.8, () -> {
            Stage alert = windowTitled("Prova dell'aiuto");
            check(alert != null, "avviso d'errore non aperto");
            if (alert == null) {
                return;
            }
            Button help = (Button) alert.getScene().getRoot().lookup(".help-button");
            check(help != null, "l'avviso d'errore non ha il «?»");
            check(Help.topicFor(alert) == HelpTopic.TROUBLESHOOTING, "avviso d'errore: " + Help.topicFor(alert));
            UiSmoke.snapshot(alert, base + "-aiuto-errore.png");
            System.out.println("SMOKE aiuto errore: argomento=" + Help.topicFor(alert).id());
            alert.close();
        });
        // Fuori dall'animazione: showAndWait non si può chiamare da un PauseTransition.
        Platform.runLater(() -> Fx.error("Prova dell'aiuto", "Un errore di prova: il «?» porta ai problemi comuni."));
    }

    private void theme(String theme) {
        MainWindow.applyTheme(stage.getScene(), theme);
        Theme.install(theme);
    }

    /** Vero quando le prove del giro aperto sono finite. */
    private boolean tourChecked;

    private void tourCheck(String name, int size, int from, int to, java.util.function.Supplier<Stage> on) {
        tourChecked = false;
        GuidedTour t = GuidedTour.running();
        if (t == null) {
            tourChecked = true;
            fail("giro " + name + " non partito");
            return;
        }
        check(t.size() == size, "giro " + name + ": passi " + t.size());
        List<Integer> missing = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            t.go(i);
            if (t.targetBounds() == null) {
                missing.add(i);
            }
        }
        check(missing.isEmpty(), "giro " + name + ": passi senza la zona da indicare " + missing);
        System.out.println("SMOKE aiuto giro-" + name + ": passi=" + t.size() + " senza-zona=" + missing);
        t.go(from + 1);
        Stage s = on.get();
        if (s == null) {
            tourChecked = true;
            fail("giro " + name + ": finestra non aperta");
            t.end();
            return;
        }
        s.toFront();
        later(0.4, () -> onScreen(name, t, s));
    }

    /**
     * Sotto il giro si deve vedere la finestra. Si fotografa lo schermo, non la scena: una finestra
     * del giro che copre tutto dalla scena non si vedrebbe.
     */
    private void onScreen(String name, GuidedTour t, Stage s) {
        Scene scene = s.getScene();
        Bounds zone = t.targetBounds();
        Bounds callout = scene.getRoot().lookup(".tour-callout").getBoundsInParent();
        BufferedImage during = screen(s);
        write(during, base + "-aiuto-giro-" + name + ".png");
        // Avanti, Indietro e la cornice che segue la zona quando la finestra cambia misura.
        int at = t.index();
        button(scene, "tour.next").fire();
        check(t.index() == at + 1, "giro " + name + ": «Avanti» porta al passo " + t.index());
        button(scene, "tour.back").fire();
        check(t.index() == at, "giro " + name + ": «Indietro» porta al passo " + t.index());
        double width = s.getWidth();
        s.setWidth(width - 120);
        later(0.3, () -> {
            Bounds now = t.targetBounds();
            check(now != null && t.framed() != null && t.framed().contains(now),
                    "giro " + name + ": la cornice non segue la zona: " + t.framed() + " " + now);
            s.setWidth(width);
            press(KeyCode.ESCAPE, scene.getRoot());
            check(GuidedTour.running() == null, "giro " + name + ": Esc non lo chiude");
            check(scene.getRoot().lookup(".tour-callout") == null, "giro " + name + ": il fumetto resta");
            later(0.4, () -> {
                double same = same(during, screen(s), zone, callout);
                System.out.println("SMOKE aiuto giro-" + name + ": zona visibile=" + same);
                tourChecked = true;
                check(same > 0.9, "giro " + name + ": la zona incorniciata non si vede: uguale solo " + same);
            });
        });
    }

    private static Button button(Scene scene, String key) {
        return scene.getRoot().lookup(".tour-callout").lookupAll(".button").stream().map(Button.class::cast)
                .filter(b -> b.getText().equals(I18n.t(key))).findFirst().orElseThrow();
    }

    /** Quanta parte della zona, fumetto escluso, è uguale nelle due immagini: da 0 a 1. */
    private static double same(BufferedImage a, BufferedImage b, Bounds zone, Bounds except) {
        int all = 0;
        int equal = 0;
        for (int y = (int) zone.getMinY() + 2; y < Math.min(zone.getMaxY() - 2, a.getHeight()); y++) {
            for (int x = (int) zone.getMinX() + 2; x < Math.min(zone.getMaxX() - 2, a.getWidth()); x++) {
                if (!except.contains(x, y)) {
                    all++;
                    equal += a.getRGB(x, y) == b.getRGB(x, y) ? 1 : 0;
                }
            }
        }
        return all == 0 ? 0 : (double) equal / all;
    }

    /** La finestra com'è sullo schermo, con ciò che le sta sopra. */
    private static BufferedImage screen(Stage s) {
        Scene scene = s.getScene();
        return image(new Robot().getScreenCapture(null, s.getX() + scene.getX(), s.getY() + scene.getY(),
                scene.getWidth(), scene.getHeight()));
    }

    private Stage dataCompareStage() {
        return windowTitled(I18n.t("datacompare.title"));
    }

    private Stage dashboardStage() {
        return windowTitled(I18n.t("dash.title"));
    }

    private void dataCompareHelp() {
        Stage s = dataCompareStage();
        check(s != null, "confronto dei dati non aperto");
        if (s == null) {
            return;
        }
        check(s.getScene().getRoot().lookup(".help-button") != null, "il confronto dei dati non ha il «?»");
        check(Help.topicFor(s) == HelpTopic.DATA_COMPARE, "F1 nel confronto dei dati: " + Help.topicFor(s));
        s.close();
    }

    private void dashboardHelp() {
        Stage s = dashboardStage();
        check(s != null, "dashboard non aperte");
        if (s == null) {
            return;
        }
        check(s.getScene().getRoot().lookup(".tool-bar .help-button") != null,
                "la barra delle dashboard non ha il «?»");
        check(Help.topicFor(s) == HelpTopic.DASHBOARDS, "F1 nelle dashboard: " + Help.topicFor(s));
        s.close();
    }

    /** Il «?» in cima al navigator. */
    private void panels() {
        if (GuidedTour.running() != null) {
            GuidedTour.running().end();
        }
        check(window.navigatorPane().lookup(".help-button") != null, "in cima al navigator manca il «?»");
    }

    private String language;

    private void english() {
        language = I18n.locale().getLanguage();
        I18n.init("en");
        Help.open(HelpTopic.DASHBOARDS, stage);
    }

    private void englishCheck() {
        HelpWindow h = HelpWindow.current();
        try {
            check(h != null && !h.manual().fallback() && h.manual().language().equals("en"),
                    "in inglese l'aiuto non mostra il manuale inglese");
            check(h != null && h.stage().getScene().getRoot().lookupAll(".help-note").stream()
                    .noneMatch(Node::isVisible), "in inglese c'è un avviso di testo italiano su una sezione tradotta");
            Manual.Section it = Manual.load("it").of(HelpTopic.DASHBOARDS);
            check(h != null && h.section().slug().equals(it.slug()) && !h.section().title().equals(it.title()),
                    "in inglese: " + (h == null ? "nessun aiuto" : h.section().title()));
            check(h != null && h.headingVisible(), "in inglese il titolo della sezione non è nella pagina visibile");
            check(h != null && h.tourButton() != null, "nella sezione delle dashboard manca «Avvia il giro guidato»");
            if (h != null) {
                h.searchField().setText("backup restore");
                check(h.hits().stream().limit(3).anyMatch(x -> x.section().slug().equals("backup-e-ripristino")),
                        "la ricerca in inglese non trova il backup: " + h.hits().stream().limit(3)
                                .map(x -> x.section().title()).toList());
                h.searchField().clear();
                UiSmoke.snapshot(h.stage(), base + "-aiuto-inglese.png");
                System.out.println("SMOKE aiuto inglese: ripiego=" + h.manual().fallback() + " sezione=«"
                        + h.section().title() + "» titolo=«" + h.stage().getTitle() + "»");
                h.stage().close();
            }
        } finally {
            I18n.init(language);
        }
    }

    // ------------------------------------------------------------------ aiuti

    /** Vero se l'aiuto mostra la sezione dell'argomento, in qualunque lingua sia il manuale. */
    private static boolean at(HelpWindow h, HelpTopic topic) {
        return h.section() == h.manual().of(topic);
    }

    private static void press(KeyCode code, Node target) {
        Event.fireEvent(target, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, false, false, false));
    }

    private static Stage windowTitled(String title) {
        return Window.getWindows().stream()
                .filter(w -> w instanceof Stage s && title.equals(s.getTitle()) && s.isShowing())
                .map(w -> (Stage) w).reduce((a, b) -> b).orElse(null);
    }

    private static void write(BufferedImage image, String path) {
        try {
            ImageIO.write(image, "png", new File(path));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static BufferedImage image(WritableImage image) {
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = image.getPixelReader();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        return out;
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void step(String name, Runnable action, double pause) {
        steps.add(new Step(name, action, pause, null));
    }

    private void step(String name, Runnable action, double pause, BooleanSupplier until) {
        steps.add(new Step(name, action, pause, until));
    }

    private void next(int i) {
        if (i >= steps.size()) {
            end();
            return;
        }
        Step s = steps.get(i);
        try {
            s.action().run();
        } catch (RuntimeException e) {
            fail(s.name() + ": " + e);
            e.printStackTrace();
        }
        if (s.until() != null) {
            waitFor(s, i, System.currentTimeMillis() + 15_000);
        } else {
            later(s.pause(), () -> next(i + 1));
        }
    }

    private void waitFor(Step s, int i, long deadline) {
        later(0.2, () -> {
            boolean ok;
            try {
                ok = s.until().getAsBoolean();
            } catch (RuntimeException e) {
                ok = false;
            }
            if (ok) {
                later(0.6, () -> next(i + 1));
            } else if (System.currentTimeMillis() > deadline) {
                fail(s.name() + ": tempo scaduto");
                next(i + 1);
            } else {
                waitFor(s, i, deadline);
            }
        });
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE aiuto ✗ " + what);
    }

    private void end() {
        System.out.println("SMOKE aiuto: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
