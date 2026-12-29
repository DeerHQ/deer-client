package deer.client.app.shell;

import deer.client.app.I18n;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javafx.beans.InvalidationListener;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;

/**
 * Il giro guidato: pochi passi che indicano, sull'interfaccia vera, dove
 * stanno le cose. Ogni passo incornicia una zona della finestra e la
 * spiega in un fumetto accanto; Avanti, Indietro, Salta, Esc per uscire.
 * Cornice e fumetto stanno nella scena della finestra, sopra il resto: una
 * finestra a parte grande quanto lei la coprirebbe, e una trasparente non
 * c'è su ogni sistema.
 * Si può riaprire dal menu Aiuto.
 */
public final class GuidedTour {
    private static GuidedTour running;

    /**
     * Un passo.
     *
     * @param title il titolo del fumetto
     * @param text la spiegazione
     * @param before che cosa preparare prima (aprire un pannello), o {@code null}
     * @param target la zona da incorniciare; {@code null} o un nodo non visibile: il fumetto va al centro
     * @param after che cosa ripristinare quando si lascia il passo o si chiude il giro, o {@code null}
     */
    public record Step(String title, String text, Runnable before, Supplier<Node> target, Runnable after) {
        public Step(String title, String text, Runnable before, Supplier<Node> target) {
            this(title, text, before, target, null);
        }
    }

    private final Stage stage;
    private final List<Step> steps;
    private final Runnable onEnd;
    private final Pane layer = new Pane();
    private final Rectangle frame = new Rectangle();
    private final VBox callout = new VBox(8);
    private final Label title = new Label();
    private final Label text = new Label();
    private final Label counter = new Label();
    private final Button back = new Button();
    private final Button next = new Button();
    private final Button skip = new Button();
    /**
     * La zona di un passo può nascere, muoversi o cambiare misura dopo che il passo è comparso: un pannello
     * appena aperto prende posto solo al disegno successivo. Dopo ogni layout la cornice la segue.
     */
    private final Runnable follow = this::follow;
    private final EventHandler<KeyEvent> keys = this::key;
    private final InvalidationListener resized = o -> place();
    private Scene followed;
    /** Dove stava il cursore prima del fumetto: ci torna alla fine. */
    private Node focusBefore;
    private Bounds placed;
    private int index = -1;

    private GuidedTour(Stage stage, List<Step> steps, Runnable onEnd) {
        this.stage = stage;
        this.steps = List.copyOf(steps);
        this.onEnd = onEnd;
        frame.getStyleClass().add("tour-highlight");
        frame.setMouseTransparent(true);
        title.getStyleClass().add("tour-title");
        text.setWrapText(true);
        text.setMaxWidth(320);
        counter.getStyleClass().add("tour-step");
        back.setText(I18n.t("tour.back"));
        skip.setText(I18n.t("tour.skip"));
        back.setOnAction(e -> go(index - 1));
        next.setOnAction(e -> {
            if (index == this.steps.size() - 1) {
                end();
            } else {
                go(index + 1);
            }
        });
        skip.setOnAction(e -> end());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(6, counter, spacer, skip, back, next);
        callout.getChildren().addAll(title, text, buttons);
        callout.getStyleClass().add("tour-callout");
        callout.setPrefWidth(360);
        layer.getChildren().addAll(frame, callout);
        layer.setPickOnBounds(false);
        // Fuori dal layout della radice: la finestra non cambia forma per il giro.
        layer.setManaged(false);
    }

    /**
     * Comincia il giro sulla finestra. Un giro già aperto si chiude prima.
     *
     * @param onEnd chiamata alla fine, anche se l'utente salta
     */
    public static GuidedTour start(Stage stage, List<Step> steps, Runnable onEnd) {
        if (running != null) {
            running.end();
        }
        GuidedTour tour = new GuidedTour(stage, steps, onEnd);
        running = tour;
        tour.open();
        tour.go(0);
        return tour;
    }

    private void open() {
        followed = stage.getScene();
        ((Pane) followed.getRoot()).getChildren().add(layer);
        followed.addPostLayoutPulseListener(follow);
        followed.addEventFilter(KeyEvent.KEY_PRESSED, keys);
        followed.widthProperty().addListener(resized);
        followed.heightProperty().addListener(resized);
    }

    /** Esc chiude il giro ovunque sia il cursore; dal fumetto Tab gira fra i suoi pulsanti. */
    private void key(KeyEvent e) {
        if (e.getCode() == KeyCode.ESCAPE) {
            e.consume();
            end();
        } else if (e.getCode() == KeyCode.TAB && !e.isControlDown() && inside(followed.getFocusOwner())) {
            e.consume();
            List<Button> order = Stream.of(skip, back, next).filter(b -> !b.isDisabled()).toList();
            int at = order.indexOf(followed.getFocusOwner());
            order.get(Math.floorMod(at + (e.isShiftDown() ? -1 : 1), order.size())).requestFocus();
        }
    }

    private boolean inside(Node n) {
        for (Node p = n; p != null; p = p.getParent()) {
            if (p == layer) {
                return true;
            }
        }
        return false;
    }

    /** Il giro aperto, o {@code null}: per le prove. */
    public static GuidedTour running() {
        return running;
    }

    /** Il passo mostrato, da 0. */
    public int index() {
        return index;
    }

    /** Quanti passi. */
    public int size() {
        return steps.size();
    }

    /** Va al passo dato. */
    public void go(int i) {
        if (i < 0 || i >= steps.size()) {
            return;
        }
        leaveStep();
        index = i;
        Step s = steps.get(i);
        if (s.before() != null) {
            s.before().run();
        }
        title.setText(s.title());
        text.setText(s.text());
        counter.setText(I18n.t("tour.counter", i + 1, steps.size()));
        back.setDisable(i == 0);
        next.setText(i == steps.size() - 1 ? I18n.t("tour.finish") : I18n.t("tour.next"));
        place();
        if (!inside(followed.getFocusOwner())) {
            focusBefore = followed.getFocusOwner();
        }
        next.requestFocus();
    }

    private void leaveStep() {
        if (index >= 0) {
            Runnable after = steps.get(index).after();
            index = -1;
            if (after != null) {
                after.run();
            }
        }
    }

    /** La zona incorniciata del passo, in coordinate della scena; {@code null} se non c'è. */
    public Bounds targetBounds() {
        if (index < 0) {
            return null;
        }
        Step s = steps.get(index);
        Node n = s.target() == null ? null : s.target().get();
        if (n == null || n.getScene() != stage.getScene()) {
            return null;
        }
        for (Node ancestor = n; ancestor != null; ancestor = ancestor.getParent()) {
            if (!ancestor.isVisible()) {
                return null;
            }
        }
        Bounds b = n.localToScene(n.getBoundsInLocal());
        return b.getWidth() < 2 || b.getHeight() < 2 ? null : b;
    }

    /** La cornice disegnata ora, in coordinate della scena; {@code null} se il fumetto è al centro. Per le prove. */
    public Bounds framed() {
        return frame.isVisible() ? frame.getBoundsInParent() : null;
    }

    private void follow() {
        if (!Objects.equals(targetBounds(), placed)) {
            place();
        }
    }

    private void place() {
        Scene scene = stage.getScene();
        if (scene == null) {
            return;
        }
        double w = scene.getWidth();
        double h = scene.getHeight();
        layer.resizeRelocate(0, 0, w, h);
        Bounds b = targetBounds();
        placed = b;
        callout.applyCss();
        callout.autosize();
        double cw = Math.max(callout.getWidth(), 360);
        double ch = Math.max(callout.getHeight(), 120);
        double x;
        double y;
        if (b == null) {
            frame.setVisible(false);
            x = (w - cw) / 2;
            y = (h - ch) / 2;
        } else {
            frame.setVisible(true);
            frame.setX(b.getMinX() - 3);
            frame.setY(b.getMinY() - 3);
            frame.setWidth(b.getWidth() + 6);
            frame.setHeight(b.getHeight() + 6);
            if (b.getMaxX() + 16 + cw <= w) {
                x = b.getMaxX() + 16;
                y = b.getMinY();
            } else if (b.getMinX() - 16 - cw >= 0) {
                x = b.getMinX() - 16 - cw;
                y = b.getMinY();
            } else {
                x = b.getMinX() + (b.getWidth() - cw) / 2;
                y = b.getMaxY() + 16 + ch <= h ? b.getMaxY() + 16 : b.getMinY() - 16 - ch;
            }
        }
        callout.relocate(clamp(x, 8, w - cw - 8), clamp(y, 8, h - ch - 8));
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(v, Math.max(min, max)));
    }

    /** Chiude il giro. */
    public void end() {
        if (followed != null) {
            followed.removePostLayoutPulseListener(follow);
            followed.removeEventFilter(KeyEvent.KEY_PRESSED, keys);
            followed.widthProperty().removeListener(resized);
            followed.heightProperty().removeListener(resized);
            leaveStep();
            boolean mine = inside(followed.getFocusOwner());
            ((Pane) followed.getRoot()).getChildren().remove(layer);
            if (mine && focusBefore != null && focusBefore.getScene() == followed) {
                focusBefore.requestFocus();
            }
            followed = null;
        }
        if (running == this) {
            running = null;
            if (onEnd != null) {
                onEnd.run();
            }
        }
    }
}
