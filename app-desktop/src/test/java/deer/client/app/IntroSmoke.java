package deer.client.app;

import deer.client.app.intro.IntroWindow;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.text.Text;
import javafx.util.Duration;

/**
 * L'introduzione animata: si muove e va avanti da sola, si ferma, si
 * sfoglia, Esc la chiude; ferma, mostra ogni scena finita e con i testi interi.
 */
final class IntroSmoke {
    private final List<String> failures = new ArrayList<>();
    private final String png;
    private final Consumer<Boolean> done;
    private int ended;

    private IntroSmoke(String png, Consumer<Boolean> done) {
        this.png = png.replaceFirst("\\.png$", "") + "-intro";
        this.done = done;
    }

    static void run(String png, Consumer<Boolean> done) {
        new IntroSmoke(png, done).moving();
    }

    private void moving() {
        IntroWindow w = IntroWindow.show(() -> ended++, false);
        check(IntroWindow.show(null, false) == w, "aperta due volte");
        check(w.moving(), "non parte da sola");
        // La prima scena dura meno di sette secondi, attesa compresa.
        later(7.5, () -> {
            check(w.index() == 1, "dopo la prima scena è alla " + w.index());
            w.setPaused(true);
            check(!w.moving(), "la pausa non la ferma");
            w.browse(3);
            check(w.index() == 3 && !w.moving(), "sfogliando in pausa riparte");
            w.setPaused(false);
            check(w.moving(), "non riprende");
            w.go(w.size() - 1);
            later(4, () -> {
                check(!w.moving(), "l'ultima scena non si ferma");
                w.setPaused(false);
                check(w.index() == 0 && w.moving(), "«Rivedi» non riparte dalla prima");
                w.stage().getScene().getFocusOwner().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "",
                        KeyCode.ESCAPE, false, false, false, false));
                later(0.5, () -> {
                    check(!w.stage().isShowing() && IntroWindow.open() == null, "Esc non la chiude");
                    check(ended == 1, "fine annunciata " + ended + " volte");
                    IntroWindow still = IntroWindow.show(null, true);
                    scene(still, 0, "");
                });
            });
        });
    }

    private void scene(IntroWindow w, int i, String size) {
        if (i == w.size()) {
            w.stage().close();
            if (size.isEmpty()) {
                // Uno schermo da 1080 punti con la scala al 200%, tolte le barre del sistema.
                later(0.3, () -> scene(IntroWindow.show(null, true, 500), 0, "-basso"));
                return;
            }
            System.out.println("SMOKE introduzione: scene=" + w.size() + " problemi=" + failures);
            done.accept(failures.isEmpty());
            return;
        }
        w.go(i);
        later(0.4, () -> {
            check(!w.moving() && w.index() == i, "ferma, ma si muove alla scena " + i);
            for (Node n : w.stage().getScene().getRoot().lookupAll(".label")) {
                if (n instanceof Label l && l.isVisible() && l.lookup(".text") instanceof Text shown
                        && !l.getText().equals(shown.getText())) {
                    failures.add("scena " + i + ": «" + l.getText() + "» si vede come «" + shown.getText() + "»");
                }
            }
            Bounds words = w.stage().getScene().getRoot().lookup(".intro-words")
                    .localToScene(w.stage().getScene().getRoot().lookup(".intro-words").getBoundsInLocal());
            check(words.getMaxY() < w.stage().getScene().getHeight() - 40, "scena " + i + size + ": testo fuori vista");
            check(size.isEmpty() || w.stage().getHeight() <= 500, "finestra più alta dello schermo");
            for (Node n : w.stage().getScene().getRoot().lookupAll(".button")) {
                Bounds b = n.localToScene(n.getBoundsInLocal());
                if (n instanceof Button && n.isVisible() && (b.getMinX() < 0
                        || b.getMaxX() > w.stage().getScene().getWidth()
                        || b.getMaxY() > w.stage().getScene().getHeight())) {
                    failures.add("scena " + i + ": un pulsante esce dalla finestra");
                }
            }
            UiSmoke.snapshot(w.stage(), png + size + "-" + i + ".png");
            scene(w, i + 1, size);
        });
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            failures.add(problem);
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
