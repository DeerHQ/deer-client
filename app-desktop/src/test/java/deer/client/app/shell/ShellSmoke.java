package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.Settings;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TabPane;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Prova a vista del blocco shell, non eseguita dai test: apre la finestra
 * vera, prova menu, pannello Script, attività, scorciatoie, preferenze e
 * suggerimenti, e salva uno screenshot per passo accanto a {@code smoke.png}.
 * Si lancia con {@link ShellSmokeMain}.
 */
public final class ShellSmoke extends Application {
    private final List<String> failures = new ArrayList<>();
    private Object window;
    private Stage stage;
    private String base;

    @Override
    public void start(Stage primary) throws Exception {
        stage = primary;
        String png = System.getProperty("smoke.png", "shell.png");
        base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        AppContext app = new AppContext();
        I18n.init(app.settings().language());
        Class<?> mw = Class.forName("deer.client.app.MainWindow");
        Constructor<?> c = mw.getDeclaredConstructor(AppContext.class, Stage.class);
        c.setAccessible(true);
        window = c.newInstance(app, stage);
        Method setOwner = Class.forName("deer.client.app.Fx").getDeclaredMethod("setOwner", Window.class);
        setOwner.setAccessible(true);
        setOwner.invoke(null, stage);
        stage.setTitle("Deer Client");
        stage.setScene((Scene) call("scene"));
        stage.setWidth(1280);
        stage.setHeight(800);
        stage.show();
        call("restoreWorkspace");
        Path scripts = app.scriptsFolder();
        Files.createDirectories(scripts.resolve("report"));
        Files.writeString(scripts.resolve("clienti.sql"), "SELECT * FROM clienti;\n");
        Files.writeString(scripts.resolve("report/ordini mensili.sql"), "SELECT 1;\n");
        Files.writeString(scripts.resolve("note.txt"), "non è uno script\n");

        List<ShortcutList.Entry> entries = ShortcutList.collect(menus());
        System.out.println("SHELL menu: " + menus().stream().map(Menu::getText).toList());
        System.out.println("SHELL scorciatoie nei menu=" + entries.size() + " doppioni="
                + ShortcutList.duplicates(entries).keySet());
        if (!ShortcutList.duplicates(entries).isEmpty()) {
            failures.add("scorciatoie doppie");
        }
        for (Menu m : menus()) {
            System.out.println("SHELL " + m.getText() + ": " + m.getItems().stream()
                    .filter(i -> !(i instanceof javafx.scene.control.SeparatorMenuItem))
                    .map(i -> i.getText() + (i.getAccelerator() == null ? "" : " [" + i.getAccelerator()
                            .getDisplayText() + "]")).toList());
        }

        BackgroundTasks.Task task = app.tasks().start("Export di ordini in CSV", () -> { });
        task.progress(0.42, "420 di 1000 righe");
        app.tasks().start("Confronto schemi", null).done("12 differenze");

        later(1.5, () -> {
            snap(stage, "-main");
            fire(I18n.t("menu.scripts"));
        });
        later(3.0, () -> {
            snap(stage, "-scripts");
            TabPane left = (TabPane) stage.getScene().getRoot().lookup(".side-tabs");
            boolean pane = left.getSelectionModel().getSelectedItem().getContent() instanceof ScriptsPane;
            System.out.println("SHELL pannello script selezionato=" + pane);
            if (!pane) {
                failures.add("pannello script");
            }
            fire(I18n.t("menu.newConsole"));
            fire(I18n.t("menu.newConsole"));
        });
        later(4.0, () -> {
            TabPane editors = (TabPane) stage.getScene().getRoot().lookup(".editor-tabs");
            int before = editors.getSelectionModel().getSelectedIndex();
            fire(I18n.t("menu.back"));
            int afterBack = editors.getSelectionModel().getSelectedIndex();
            fire(I18n.t("menu.forward"));
            int afterForward = editors.getSelectionModel().getSelectedIndex();
            fire(I18n.t("menu.previousTab"));
            int afterPrev = editors.getSelectionModel().getSelectedIndex();
            System.out.println("SHELL schede=" + editors.getTabs().size() + " indice=" + before + " indietro="
                    + afterBack + " avanti=" + afterForward + " precedente=" + afterPrev);
            if (afterBack != before - 1 || afterForward != before || afterPrev != before - 1) {
                failures.add("navigazione tra schede");
            }
            int n = editors.getTabs().size();
            fire(I18n.t("menu.closeTab"));
            System.out.println("SHELL chiudi scheda: " + n + " -> " + editors.getTabs().size());
            if (editors.getTabs().size() != n - 1) {
                failures.add("chiudi scheda");
            }
            fire(I18n.t("menu.tasks"));
        });
        later(5.0, () -> {
            snapWindow(I18n.t("tasks.title"), "-tasks");
            fire(I18n.t("menu.shortcuts"));
        });
        var profile = app.connections().all().getFirst();
        later(6.0, () -> {
            snapWindow(I18n.t("shortcuts.title"), "-shortcuts");
            app.sessions().connect(profile).thenCompose(s -> s.execute(
                    "UPDATE clienti SET credito = credito WHERE id = 1",
                    new deer.client.engine.ExecutionOptions(100, 100, true))).join();
            int pending = PendingTransactionsDialog.pending(app).size();
            System.out.println("SHELL transazioni in sospeso=" + pending);
            if (pending != 1) {
                failures.add("transazioni in sospeso");
            }
            fire(I18n.t("menu.pending"));
        });
        later(7.0, () -> {
            snapWindow(I18n.t("pending.title"), "-pending");
            app.sessions().session(profile.id()).orElseThrow().rollback().join();
            app.updateSettings(app.settings().withEditor(new Settings.Editor("", 18, "", 15, 0, true)));
            call("applyFonts");
            deer.client.app.ui.Theme.install(deer.client.app.ui.Theme.current());
            Platform.runLater(() -> fire(I18n.t("menu.preferences")));
        });
        later(8.5, () -> {
            Stage prefs = find(I18n.t("prefs.title"));
            if (prefs == null) {
                failures.add("preferenze");
                return;
            }
            ListView<?> sections = sections(prefs);
            System.out.println("SHELL sezioni delle preferenze=" + sections.getItems().stream()
                    .map(s -> ((PreferencesSections.Section) s).title()).toList());
            sections.getSelectionModel().select(1);
        });
        later(9.0, () -> snapWindow(I18n.t("prefs.title"), "-prefs-editor"));
        later(9.2, () -> sections(find(I18n.t("prefs.title"))).getSelectionModel().select(2));
        later(9.7, () -> snapWindow(I18n.t("prefs.title"), "-prefs-format"));
        later(9.9, () -> sections(find(I18n.t("prefs.title"))).getSelectionModel().select(3));
        later(10.4, () -> {
            snapWindow(I18n.t("prefs.title"), "-prefs-results");
            find(I18n.t("prefs.title")).close();
        });
        later(11.0, () -> {
            snap(stage, "-fonts");
            Platform.runLater(() -> fire(I18n.t("menu.tips")));
        });
        later(12.0, () -> {
            snapWindow(I18n.t("tips.title"), "-tips");
            find(I18n.t("tips.title")).close();
        });
        later(12.5, () -> {
            app.updateSettings(app.settings().withEditor(Settings.Editor.defaults()));
            snap(stage, "-end");
            boolean closed = (Boolean) call("close");
            app.close();
            deer.client.app.UiSmoke.reportJdbc();
            System.out.println("SHELL esito=" + (failures.isEmpty() && closed ? "OK" : "FALLITO " + failures));
            Platform.exit();
            System.exit(failures.isEmpty() && closed ? 0 : 1);
        });
    }

    private List<Menu> menus() {
        return ((MenuBar) stage.getScene().getRoot().lookup(".menu-bar")).getMenus();
    }

    private void fire(String text) {
        for (Menu m : menus()) {
            for (MenuItem i : m.getItems()) {
                if (text.equals(i.getText())) {
                    i.fire();
                    return;
                }
            }
        }
        failures.add("voce mancante: " + text);
        System.out.println("SHELL voce mancante: " + text);
    }

    private Object call(String name) {
        try {
            Method m = window.getClass().getDeclaredMethod(name);
            m.setAccessible(true);
            return m.invoke(window);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Stage find(String title) {
        for (Window w : Window.getWindows()) {
            if (w instanceof Stage s && title.equals(s.getTitle())) {
                return s;
            }
        }
        return null;
    }

    private void snapWindow(String title, String suffix) {
        Stage s = find(title);
        if (s == null) {
            failures.add("finestra mancante: " + title);
            System.out.println("SHELL finestra mancante: " + title);
            return;
        }
        snap(s, suffix);
        if (!s.equals(stage) && s.getModality() == javafx.stage.Modality.NONE) {
            s.close();
        }
    }

    private void snap(Stage s, String suffix) {
        WritableImage image = s.getScene().snapshot(null);
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = image.getPixelReader();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        try {
            ImageIO.write(out, "png", new File(base + suffix + ".png"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static ListView<?> sections(Stage prefs) {
        return (ListView<?>) prefs.getScene().getRoot().lookup(".prefs-sections");
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
