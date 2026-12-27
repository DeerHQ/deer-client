package deer.client.app.intro;

import javafx.scene.Node;
import javafx.scene.layout.Pane;

/**
 * Una scena dell'introduzione. Non ha un'animazione sua: disegna com'è a un
 * dato istante, così si può fermare, riprendere o mostrare già finita.
 */
abstract class IntroScene {
    /** Le misure della zona disegnata. */
    static final double WIDTH = 880;
    static final double HEIGHT = 360;

    final String title;
    final String text;
    /** Quanti secondi si muove. */
    final double seconds;
    final Pane pane = new Pane();

    IntroScene(String title, String text, double seconds) {
        this.title = title;
        this.text = text;
        this.seconds = seconds;
        pane.setMinSize(WIDTH, HEIGHT);
        pane.setPrefSize(WIDTH, HEIGHT);
        pane.setMaxSize(WIDTH, HEIGHT);
    }

    /** Disegna la scena com'è dopo {@code t} secondi. */
    abstract void at(double t);

    /** Da 0 a 1 fra {@code start} e {@code start + length}. */
    static double part(double t, double start, double length) {
        return Math.max(0, Math.min(1, (t - start) / length));
    }

    /** Parte in fretta e si posa piano. */
    static double ease(double t, double start, double length) {
        return 1 - Math.pow(1 - part(t, start, length), 3);
    }

    /** Come {@link #ease}, ma passa un poco oltre il segno e torna. */
    static double spring(double t, double start, double length) {
        double x = part(t, start, length) - 1;
        return 1 + 2.7 * x * x * x + 1.7 * x * x;
    }

    /** Su e giù: 0, poi 1 a metà, poi 0. Per un tasto che si preme. */
    static double press(double t, double start, double length) {
        return Math.sin(Math.PI * part(t, start, length));
    }

    /** Fa entrare un nodo da {@code dy} punti più in basso, mentre compare. */
    static void rise(Node n, double t, double start, double dy) {
        double k = ease(t, start, 0.6);
        n.setOpacity(k);
        n.setTranslateY((1 - k) * dy);
    }

    /** Quanti caratteri di un testo sono già scritti. */
    static String typed(String s, double t, double start, double length) {
        return s.substring(0, (int) Math.round(s.length() * part(t, start, length)));
    }
}
