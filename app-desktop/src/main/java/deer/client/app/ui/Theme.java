package deer.client.app.ui;

import java.util.ArrayList;
import java.util.List;
import javafx.application.ColorScheme;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.scene.Scene;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

/**
 * Il tema dell'interfaccia: i fogli di stile comuni, quello dei colori
 * (chiaro o scuro) e quello dei font scelti da {@link Fonts}. Dopo
 * {@link #install(String)} ogni finestra che si apre, compresi gli avvisi e
 * le finestre di dialogo, riceve gli stessi fogli: il tema scuro vale ovunque.
 * I popup (menu, suggerimenti, completamento) li ereditano dalla finestra
 * che li apre. Su Windows anche la barra del titolo prende il colore del tema
 * ({@link TitleBars}).
 *
 * <p>Il tema {@code system} segue l'aspetto del sistema operativo
 * ({@link Platform.Preferences#getColorScheme()}) e cambia da solo quando
 * l'utente lo cambia nel sistema. La modalità presentazione aggiunge un
 * foglio che ingrandisce i caratteri.
 */
public final class Theme {
    private static final String BASE = "/deer/client/app/";
    /** Il tema che segue il sistema operativo. */
    public static final String SYSTEM = "system";
    private static String current = "light";
    private static String setting = "light";
    private static boolean presentation;
    private static boolean installed;
    private static boolean following;
    private static final List<Runnable> LISTENERS = new ArrayList<>();

    private Theme() {}

    /** Il tema in uso: {@code light} o {@code dark}, anche quando la scelta è {@code system}. */
    public static synchronized String current() {
        return current;
    }

    /** La scelta dell'utente: {@code light}, {@code dark} o {@code system}. */
    public static synchronized String setting() {
        return setting;
    }

    /**
     * Il tema da usare per una scelta: {@code system} diventa il tema del
     * sistema operativo (chiaro se JavaFX non lo sa dire).
     */
    public static String resolve(String choice) {
        if (SYSTEM.equals(choice)) {
            return systemIsDark() ? "dark" : "light";
        }
        return "dark".equals(choice) ? "dark" : "light";
    }

    /** Vero se il sistema operativo usa l'aspetto scuro. */
    public static boolean systemIsDark() {
        try {
            return Platform.getPreferences().getColorScheme() == ColorScheme.DARK;
        } catch (RuntimeException e) {
            // Senza toolkit (nei test) le preferenze del sistema non ci sono.
            return false;
        }
    }

    /** Accende o spegne i caratteri più grandi della modalità presentazione, in tutte le finestre. */
    public static void setPresentation(boolean on) {
        synchronized (Theme.class) {
            presentation = on;
        }
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!(w instanceof PopupWindow) && w.getScene() != null) {
                w.getScene().getStylesheets().setAll(stylesheets(current()));
            }
        }
    }

    /** Vero se la modalità presentazione è accesa. */
    private static volatile int scale = 100;
    private static volatile Boolean highContrast;
    private static volatile Boolean reducedMotion;

    /** Scala, alto contrasto e movimento: valgono subito in tutte le finestre. */
    public static void setAppearance(int percent, Boolean contrast, Boolean motion) {
        scale = percent;
        Icons.FACTOR.set(percent / 100.0);
        highContrast = contrast;
        reducedMotion = motion;
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!(w instanceof PopupWindow) && w.getScene() != null) {
                w.getScene().getStylesheets().setAll(stylesheets(current()));
                ScaledWindows.apply(w);
            }
        }
    }

    /** La scala dell'interfaccia: 1 al 100%. */
    public static javafx.beans.property.ReadOnlyDoubleProperty scaleFactor() {
        return Icons.FACTOR;
    }

    /** La scelta manuale, o il contrasto elevato del sistema dove si può leggere (Windows). */
    private static boolean highContrast() {
        Boolean choice = highContrast;
        if (choice != null) {
            return choice;
        }
        try {
            return Boolean.TRUE.equals(Platform.getPreferences().get("Windows.SPI.HighContrast"));
        } catch (RuntimeException e) {
            // Senza toolkit (nei test) le preferenze del sistema non ci sono.
            return false;
        }
    }

    /** La scelta manuale, o la preferenza del sistema. */
    public static boolean reducedMotion() {
        Boolean choice = reducedMotion;
        return choice != null ? choice : Platform.getPreferences().isReducedMotion();
    }

    public static synchronized boolean presentation() {
        return presentation;
    }

    /** Chiama {@code listener} quando il tema in uso cambia da solo, perché il sistema è cambiato. */
    public static synchronized void addListener(Runnable listener) {
        LISTENERS.add(listener);
    }

    /** I fogli di stile del tema, nell'ordine in cui vanno applicati. */
    public static List<String> stylesheets(String theme) {
        List<String> out = new ArrayList<>(List.of(url("app.css"), url("widgets.css"), url("features.css"),
                url("shell.css"), url("grid.css"), url("sqleditor.css"), url("objects.css"), url("tools.css"),
                url("ai.css"), url("analysis.css"), url("interfaccia.css"), url("home.css"),
                url("help.css"), url("dark".equals(resolve(theme)) ? "dark.css" : "light.css")));
        if (highContrast()) {
            out.add(url("dark".equals(resolve(theme)) ? "contrast-dark.css" : "contrast-light.css"));
        }
        String fonts = Fonts.stylesheet();
        if (presentation()) {
            out.add(url("presentation.css"));
        }
        if (scale != 100) {
            // Prima dei caratteri scelti a mano per editor e griglia, che restano come sono.
            out.add(ScaledStyles.stylesheet(out, scale));
        }
        out.add(fonts);
        return List.copyOf(out);
    }

    /** Solo il foglio dei colori di un tema: per l'anteprima nelle preferenze. */
    public static String colors(String theme) {
        return url("dark".equals(resolve(theme)) ? "dark.css" : "light.css");
    }

    /** Applica il tema a una scena. */
    public static void apply(Scene scene, String theme) {
        synchronized (Theme.class) {
            setting = theme == null ? "light" : theme;
            current = resolve(theme);
        }
        if (scene != null) {
            scene.getStylesheets().setAll(stylesheets(current()));
        }
    }

    /**
     * Applica il tema a tutte le finestre aperte e, la prima volta, a ogni
     * finestra che si aprirà. Va chiamato sul thread dell'interfaccia.
     */
    public static void install(String theme) {
        synchronized (Theme.class) {
            setting = theme == null ? "light" : theme;
            current = resolve(theme);
        }
        followSystem();
        for (Window w : List.copyOf(Window.getWindows())) {
            style(w);
        }
        if (!installed) {
            installed = true;
            Window.getWindows().addListener((ListChangeListener<Window>) change -> {
                while (change.next()) {
                    for (Window w : change.getAddedSubList()) {
                        style(w);
                    }
                }
            });
        }
    }

    /** La prima volta, ascolta l'aspetto del sistema: con la scelta {@code system} il tema cambia da solo. */
    private static void followSystem() {
        synchronized (Theme.class) {
            if (following) {
                return;
            }
            following = true;
        }
        try {
            Platform.getPreferences().colorSchemeProperty().addListener((o, a, b) -> {
                if (SYSTEM.equals(setting())) {
                    install(SYSTEM);
                    List<Runnable> copy;
                    synchronized (Theme.class) {
                        copy = List.copyOf(LISTENERS);
                    }
                    copy.forEach(Runnable::run);
                }
            });
        } catch (RuntimeException e) {
            // Senza toolkit non c'è nulla da seguire.
        }
    }

    private static void style(Window w) {
        if (w instanceof PopupWindow) {
            return;
        }
        // A ogni apertura, prima che si veda: chi si riapre ha una finestra di sistema nuova.
        TitleBars.setDark(w, "dark".equals(current()));
        if (w.getScene() != null) {
            w.getScene().getStylesheets().setAll(stylesheets(current()));
        }
        if (w.getProperties().putIfAbsent(Theme.class, Boolean.TRUE) != null) {
            return;
        }
        w.addEventHandler(javafx.stage.WindowEvent.WINDOW_SHOWN, e -> ScaledWindows.apply(w));
        w.sceneProperty().addListener((o, a, scene) -> {
            if (scene != null) {
                scene.getStylesheets().setAll(stylesheets(current()));
            }
        });
    }

    private static String url(String name) {
        return Theme.class.getResource(BASE + name).toExternalForm();
    }
}
