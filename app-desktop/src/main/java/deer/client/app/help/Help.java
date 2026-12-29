package deer.client.app.help;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.Keymap;
import deer.client.app.ui.A11y;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

/**
 * L'aiuto in linea, da un posto solo. {@link #install(AppContext)} lo
 * aggancia a ogni finestra che si apre. La scorciatoia del manuale apre la
 * sezione giusta ({@link HelpContext}). Nei dialoghi con un argomento il «?»
 * compare accanto agli altri pulsanti e nelle finestre degli strumenti compare
 * in fondo alla barra. {@link #button(HelpTopic)} fa un «?» da mettere dove si vuole.
 */
public final class Help {
    /** Il repository, per i collegamenti del manuale ad altri file del progetto. */
    static final String REPOSITORY = "https://github.com/DeerHQ/deer-client/blob/main/";
    private static final String BUTTON_CLASS = "help-button";
    private static final Object MARK = Help.class;

    private static AppContext app;
    private static Manual manual;
    private static String manualLanguage;
    private static Supplier<List<Tour>> tours = List::of;

    /**
     * Un giro guidato offerto dalla finestra dell'aiuto e dal menu.
     *
     * @param topic la sezione del manuale che ne parla, dove l'aiuto offre di avviarlo; o {@code null}
     */
    public record Tour(String title, Runnable start, HelpTopic topic) {
        /** Un giro senza una sezione sua. */
        public Tour(String title, Runnable start) {
            this(title, start, null);
        }
    }

    private Help() {}

    /** Aggancia l'aiuto a ogni finestra, una volta sola. */
    public static void install(AppContext context) {
        if (app != null) {
            app = context;
            return;
        }
        app = context;
        for (Window w : List.copyOf(Window.getWindows())) {
            watch(w);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : change.getAddedSubList()) {
                    watch(w);
                }
            }
        });
    }

    /** I giri guidati da offrire, chiesti ogni volta che si apre l'aiuto. */
    public static void tours(Supplier<List<Tour>> supplier) {
        tours = supplier;
    }

    /** Il manuale nella lingua dell'interfaccia, letto una volta. */
    public static synchronized Manual manual() {
        String lang = I18n.locale().getLanguage();
        if (manual == null || !lang.equals(manualLanguage)) {
            manual = Manual.load(lang);
            manualLanguage = lang;
        }
        return manual;
    }

    /** Apre l'aiuto sull'argomento. */
    public static HelpWindow open(HelpTopic topic) {
        return open(topic, Fx.mainWindow());
    }

    /** Apre l'aiuto sull'argomento, chiesto dalla finestra data. */
    public static HelpWindow open(HelpTopic topic, Window from) {
        return HelpWindow.show(manual(), topic, from, Help::browse, tours.get());
    }

    /** Apre l'aiuto sulla sezione di quello che si sta facendo nella finestra. */
    public static HelpWindow openFor(Window window) {
        return open(topicFor(window), window);
    }

    /** L'argomento della finestra; la pagina iniziale se non ne ha uno. */
    public static HelpTopic topicFor(Window window) {
        return HelpContext.of(window).orElse(HelpTopic.HOME);
    }

    /** Un pulsante «?» che apre l'argomento dato. */
    public static Button button(HelpTopic topic) {
        Button b = new Button("?");
        b.getStyleClass().add(BUTTON_CLASS);
        b.setFocusTraversable(true);
        A11y.name(b, I18n.t("help.button"));
        // Il titolo della sezione viene dal manuale: si legge quando il suggerimento si mostra, non
        // quando nasce il pulsante, che all'avvio non deve aspettare il manuale.
        Tooltip tip = new Tooltip();
        tip.setOnShowing(e -> tip.setText(I18n.t("help.buttonTip", heading(topic))));
        b.setTooltip(tip);
        b.setOnAction(e -> open(topic, b.getScene() == null ? Fx.mainWindow() : b.getScene().getWindow()));
        return b;
    }

    /**
     * Un pulsante «?» che segue il fuoco della finestra: apre la sezione del
     * pannello in cui si stava lavorando. Per la barra di stato della
     * finestra principale.
     */
    public static Button contextButton(Window window) {
        Button b = new Button("?");
        b.getStyleClass().addAll(BUTTON_CLASS, "help-context-button");
        b.setFocusTraversable(false);
        A11y.name(b, I18n.t("help.button"));
        Tooltip tip = new Tooltip();
        b.setTooltip(tip);
        // Il pulsante non prende il fuoco: l'argomento è quello del pannello attivo.
        b.setOnAction(e -> openFor(window));
        tip.setOnShowing(e -> tip.setText(I18n.t("help.buttonTip", heading(topicFor(window)))));
        return b;
    }

    private static String heading(HelpTopic topic) {
        try {
            return manual().of(topic).title();
        } catch (RuntimeException e) {
            return topic.heading();
        }
    }

    // ------------------------------------------------------------------ finestre

    private static void watch(Window window) {
        if (window instanceof PopupWindow || window.getProperties().putIfAbsent(MARK, Boolean.TRUE) != null) {
            return;
        }
        EventHandler<KeyEvent> shortcut = e -> {
            KeyCombination key = Keymap.effective("menu.docs");
            if (key != null && key.match(e)) {
                e.consume();
                openFor(window);
            }
        };
        if (window.getScene() != null) {
            window.getScene().addEventFilter(KeyEvent.KEY_PRESSED, shortcut);
        }
        window.sceneProperty().addListener((o, a, scene) -> {
            if (a != null) {
                a.removeEventFilter(KeyEvent.KEY_PRESSED, shortcut);
            }
            if (scene != null) {
                scene.addEventFilter(KeyEvent.KEY_PRESSED, shortcut);
            }
        });
        if (window.isShowing()) {
            addButton(window);
        }
        window.showingProperty().addListener((o, a, showing) -> {
            if (showing) {
                addButton(window);
            }
        });
    }

    /**
     * Mette il «?» nella finestra, se ha un argomento: nei dialoghi accanto
     * ai pulsanti, nelle altre finestre in fondo alla prima barra degli
     * strumenti. La finestra principale ha il suo nella barra di stato.
     */
    static void addButton(Window window) {
        Scene scene = window.getScene();
        if (scene == null || window == Fx.mainWindow() || scene.getRoot() == null
                || scene.getRoot().lookup("." + BUTTON_CLASS) != null || scene.getRoot().lookup(".main-toolbar") != null) {
            return;
        }
        Optional<HelpTopic> topic = HelpContext.of(window);
        if (topic.isEmpty()) {
            return;
        }
        if (scene.getRoot() instanceof DialogPane pane) {
            Runnable put = () -> {
                if (pane.lookup("." + BUTTON_CLASS) == null && pane.lookup(".button-bar") instanceof ButtonBar bar) {
                    Button b = button(topic.get());
                    ButtonBar.setButtonData(b, ButtonBar.ButtonData.HELP_2);
                    bar.getButtons().add(b);
                    Platform.runLater(() -> widen(window, pane, bar));
                }
            };
            put.run();
            // Il dialogo rifà la barra quando cambiano i suoi pulsanti.
            pane.getButtonTypes().addListener((ListChangeListener<Object>) c -> Platform.runLater(put));
            return;
        }
        for (Node n : scene.getRoot().lookupAll(".tool-bar")) {
            if (n instanceof ToolBar bar && n.isVisible()) {
                javafx.scene.layout.Region spacer = new javafx.scene.layout.Region();
                javafx.scene.layout.HBox.setHgrow(spacer, javafx.scene.layout.Priority.ALWAYS);
                spacer.setMinWidth(8);
                bar.getItems().addAll(spacer, button(topic.get()));
                return;
            }
        }
    }

    /**
     * Il dialogo è già misurato senza il «?»: se ora la barra non ci sta, la
     * finestra si allarga, invece di tagliare i testi dei pulsanti.
     */
    private static void widen(Window window, DialogPane pane, ButtonBar bar) {
        pane.applyCss();
        pane.layout();
        double missing = bar.prefWidth(-1) - bar.getWidth();
        if (window.isShowing() && bar.getWidth() > 0 && missing > 0) {
            window.setWidth(window.getWidth() + Math.ceil(missing));
        }
    }

    // ------------------------------------------------------------------ collegamenti

    /** L'indirizzo nel repository di un collegamento relativo del manuale ({@code docs/}). */
    static String repositoryUrl(String target) {
        List<String> parts = new ArrayList<>(List.of("docs"));
        String path = target;
        String anchor = "";
        int hash = path.indexOf('#');
        if (hash >= 0) {
            anchor = path.substring(hash);
            path = path.substring(0, hash);
        }
        for (String p : path.split("/")) {
            if (p.equals("..")) {
                if (!parts.isEmpty()) {
                    parts.removeLast();
                }
            } else if (!p.isEmpty() && !p.equals(".")) {
                parts.add(p);
            }
        }
        return REPOSITORY + String.join("/", parts) + anchor;
    }

    private static void browse(String url) {
        if (app == null) {
            return;
        }
        app.background().execute(() -> {
            try {
                app.platform().desktop().browse(URI.create(url));
            } catch (Exception e) {
                Fx.error(I18n.t("help.title"), e);
            }
        });
    }
}
