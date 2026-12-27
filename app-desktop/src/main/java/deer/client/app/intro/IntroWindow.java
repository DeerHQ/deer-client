package deer.client.app.intro;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.WindowFit;
import deer.client.app.ui.Theme;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.AccessibleAttribute;
import javafx.scene.AccessibleRole;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * L'introduzione animata del primo avvio: il logo si compone, poi una scena
 * per ognuno dei comandi principali. Va avanti da sola, si può fermare,
 * sfogliare e saltare; si riapre dal menu Aiuto. Con le animazioni ridotte
 * dal sistema, o con un lettore di schermo acceso, le scene sono ferme e si
 * passa alla successiva solo a mano.
 */
public final class IntroWindow {
    /** Quanto resta ferma una scena finita prima della successiva. */
    private static final double READ = 2.2;

    private static final double HEIGHT = 594;
    /** La barra del titolo, che prima di mostrare la finestra non si conosce. */
    private static final double TITLE_BAR = 48;

    private static IntroWindow open;

    private final Stage stage = new Stage();
    private final List<IntroScene> scenes = CommandScenes.all();
    private final Runnable onEnd;
    private boolean still;
    /** Il disegno: per il lettore di schermo è una figura sola, che non aggiunge nulla a titolo e testo. */
    private final StackPane hero = new StackPane() {
        @Override
        public Object queryAccessibleAttribute(AccessibleAttribute attribute, Object... parameters) {
            return attribute == AccessibleAttribute.CHILDREN ? FXCollections.emptyObservableList()
                    : super.queryAccessibleAttribute(attribute, parameters);
        }
    };
    private final VBox words = new VBox(8);
    /** Quanto si riduce il disegno perché titolo e testo restino in vista su uno schermo basso. */
    private final double scale;
    private final Label title = new Label();
    private final Label text = new Label();
    private final Label counter = new Label();
    private final List<Region> bars = new ArrayList<>();
    private final Button skip = new Button(I18n.t("tour.skip"));
    private final Button pause = new Button();
    private final Button back = new Button(I18n.t("tour.back"));
    private final Button next = new Button();
    /** I secondi trascorsi nella scena mostrata. */
    private final DoubleProperty clock = new SimpleDoubleProperty();
    private Timeline timeline;
    private boolean paused;
    private int index;

    private final ChangeListener<Boolean> calmer = (o, a, on) -> {
        if (on) {
            stand();
        }
    };

    private IntroWindow(Runnable onEnd, boolean still, double screenHeight) {
        this.onEnd = onEnd;
        this.still = still;
        double missing = Math.max(0, HEIGHT + TITLE_BAR - screenHeight);
        this.scale = Math.max(0.4, (IntroScene.HEIGHT - missing) / IntroScene.HEIGHT);
        title.getStyleClass().add("intro-title");
        text.getStyleClass().add("intro-text");
        text.setWrapText(true);
        text.setMaxWidth(700);
        text.setMinHeight(Region.USE_PREF_SIZE);
        for (Label l : List.of(title, text)) {
            l.setAlignment(Pos.CENTER);
            l.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        }
        hero.getStyleClass().add("intro-hero");
        hero.setMinHeight(IntroScene.HEIGHT * scale);
        hero.setPrefHeight(IntroScene.HEIGHT * scale);
        hero.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        // Ciò che entra dai bordi non esce dalla zona disegnata.
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(hero.widthProperty());
        clip.heightProperty().bind(hero.heightProperty());
        hero.setClip(clip);

        HBox progress = new HBox(6);
        progress.setAlignment(Pos.CENTER);
        for (int i = 0; i < scenes.size(); i++) {
            Region fill = new Region();
            fill.getStyleClass().add("intro-bar-fill");
            fill.setMaxWidth(0);
            StackPane bar = new StackPane(fill);
            bar.setAlignment(Pos.CENTER_LEFT);
            bar.getStyleClass().add("intro-bar");
            bar.setPrefWidth(44);
            bars.add(fill);
            progress.getChildren().add(bar);
        }
        counter.getStyleClass().add("tour-step");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox buttons = new HBox(8, skip, counter, gap, pause, back, next);
        buttons.setAlignment(Pos.CENTER_LEFT);
        skip.setCancelButton(true);
        next.getStyleClass().add("accent");
        skip.setOnAction(e -> stage.close());
        next.setDefaultButton(true);
        back.setOnAction(e -> browse(index - 1));
        next.setOnAction(e -> {
            if (index == scenes.size() - 1) {
                stage.close();
            } else {
                browse(index + 1);
            }
        });
        pause.setOnAction(e -> setPaused(!paused));
        pause.setVisible(!still);
        pause.setManaged(!still);

        words.getChildren().addAll(title, text);
        words.getStyleClass().add("intro-words");
        words.setAccessibleRole(AccessibleRole.TEXT);
        words.setAlignment(Pos.TOP_CENTER);
        words.setMinHeight(84);
        VBox content = new VBox(14, hero, words, progress);
        content.setAlignment(Pos.TOP_CENTER);
        // Con caratteri grandi o uno schermo basso scorre il contenuto e i pulsanti restano.
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setFocusTraversable(false);
        scroll.getStyleClass().add("intro-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        VBox root = new VBox(14, scroll, buttons);
        root.getStyleClass().add("intro-window");

        clock.addListener((o, a, t) -> draw(t.doubleValue()));
        Scene scene = new Scene(root, IntroScene.WIDTH + 48, HEIGHT - IntroScene.HEIGHT * (1 - scale));
        Theme.apply(scene, Theme.setting());
        stage.setScene(scene);
        stage.setTitle(I18n.t("intro.title"));
        stage.initOwner(Fx.owner());
        stage.initModality(Modality.WINDOW_MODAL);
        WindowFit.toScreen(stage);
        stage.setOnHidden(e -> ended());
        Platform.accessibilityActiveProperty().addListener(calmer);
        Platform.getPreferences().reducedMotionProperty().addListener(calmer);
    }

    /**
     * Apre l'introduzione dall'inizio; se è già aperta la porta davanti.
     *
     * @param onEnd chiamata alla chiusura, anche se l'utente salta
     */
    public static IntroWindow show(Runnable onEnd) {
        return show(onEnd, Platform.isAccessibilityActive() || Platform.getPreferences().isReducedMotion());
    }

    /** Come {@link #show(Runnable)}; {@code still}: scene ferme, che non avanzano da sole. */
    public static IntroWindow show(Runnable onEnd, boolean still) {
        return show(onEnd, still, Screen.getPrimary().getVisualBounds().getHeight());
    }

    /** Come {@link #show(Runnable, boolean)}, per uno schermo alto {@code screenHeight} punti: per le prove. */
    public static IntroWindow show(Runnable onEnd, boolean still, double screenHeight) {
        if (open != null) {
            open.stage.toFront();
            return open;
        }
        open = new IntroWindow(onEnd, still, screenHeight);
        open.go(0);
        open.stage.show();
        (still ? open.words : open.next).requestFocus();
        return open;
    }

    /** L'introduzione aperta, o {@code null}: per le prove. */
    public static IntroWindow open() {
        return open;
    }

    public Stage stage() {
        return stage;
    }

    public int index() {
        return index;
    }

    public int size() {
        return scenes.size();
    }

    /** Vero se la scena si sta muovendo o sta per lasciare il posto alla successiva. */
    public boolean moving() {
        return timeline != null && timeline.getStatus() == Animation.Status.RUNNING;
    }

    /** Va alla scena data come i pulsanti: in pausa la mostra finita e resta in pausa. */
    public void browse(int i) {
        boolean stay = paused;
        go(i);
        if (stay && timeline != null) {
            double end = scenes.get(index).seconds;
            timeline.playFrom(Duration.seconds(end));
            timeline.pause();
            paused = true;
            show(end);
            pauseText();
        }
    }

    /** Smette di muoversi: un lettore di schermo si è acceso, o il sistema chiede meno animazioni. */
    private void stand() {
        still = true;
        if (timeline != null) {
            timeline.stop();
            timeline = null;
        }
        pause.setVisible(false);
        pause.setManaged(false);
        go(index);
    }

    /** Va alla scena data e la fa partire dall'inizio. */
    public void go(int i) {
        if (i < 0 || i >= scenes.size()) {
            return;
        }
        if (timeline != null) {
            timeline.stop();
        }
        index = i;
        IntroScene s = scenes.get(i);
        title.setText(s.title);
        text.setText(s.text);
        counter.setText(I18n.t("tour.counter", i + 1, scenes.size()));
        back.setDisable(i == 0);
        next.setText(i == scenes.size() - 1 ? I18n.t("intro.finish") : I18n.t("tour.next"));
        s.pane.setScaleX(scale);
        s.pane.setScaleY(scale);
        // Il gruppo occupa le misure già ridotte.
        hero.getChildren().setAll(new Group(s.pane));
        words.setAccessibleText(s.title + ". " + s.text);
        words.setFocusTraversable(still);
        paused = false;
        if (still) {
            show(s.seconds);
            // Il lettore di schermo legge la scena nuova; Invio va comunque avanti.
            words.requestFocus();
        } else {
            boolean last = i == scenes.size() - 1;
            double end = last ? s.seconds : s.seconds + READ;
            show(0);
            timeline = new Timeline(new KeyFrame(Duration.ZERO, new KeyValue(clock, 0)),
                    new KeyFrame(Duration.seconds(end), new KeyValue(clock, end, Interpolator.LINEAR)));
            timeline.setOnFinished(e -> {
                if (last) {
                    pauseText();
                } else {
                    go(index + 1);
                }
            });
            timeline.play();
        }
        pauseText();
    }

    /** Ferma l'animazione dov'è, o la riprende. Finita l'ultima scena, riparte dalla prima. */
    public void setPaused(boolean stop) {
        if (timeline == null) {
            return;
        }
        if (timeline.getStatus() == Animation.Status.STOPPED) {
            go(0);
            return;
        }
        paused = stop;
        if (stop) {
            timeline.pause();
        } else {
            timeline.play();
        }
        pauseText();
    }

    private void pauseText() {
        boolean over = timeline != null && timeline.getStatus() == Animation.Status.STOPPED;
        pause.setText(I18n.t(over ? "intro.replay" : paused ? "intro.resume" : "intro.pause"));
    }

    private void show(double t) {
        clock.set(t);
        // L'orologio può essere già lì: la scena nuova va disegnata lo stesso.
        draw(t);
    }

    private void draw(double t) {
        IntroScene s = scenes.get(index);
        s.at(t);
        double in = still ? 1 : IntroScene.ease(t, 0, 0.5);
        title.setOpacity(in);
        title.setTranslateY((1 - in) * 14);
        text.setOpacity(in);
        for (int i = 0; i < bars.size(); i++) {
            double k = i < index ? 1 : i > index ? 0 : Math.min(1, t / s.seconds);
            bars.get(i).setMaxWidth(44 * k);
        }
    }

    private void ended() {
        if (timeline != null) {
            timeline.stop();
        }
        Platform.accessibilityActiveProperty().removeListener(calmer);
        Platform.getPreferences().reducedMotionProperty().removeListener(calmer);
        if (open == this) {
            open = null;
        }
        if (onEnd != null) {
            // Dopo la chiusura: chi segue può aprire un dialogo che aspetta. Se si chiude tutta l'app, niente.
            Window owner = stage.getOwner();
            Platform.runLater(() -> {
                if (owner == null || owner.isShowing()) {
                    onEnd.run();
                }
            });
        }
    }
}
