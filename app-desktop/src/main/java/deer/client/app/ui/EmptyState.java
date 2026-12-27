package deer.client.app.ui;

import java.util.ArrayList;
import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import java.util.List;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Lo stato vuoto di un pannello: un'icona in un cerchio, un titolo, una riga
 * che dice che cosa fare e, se servono, uno o due pulsanti e i tasti da
 * premere. Il primo pulsante è quello principale. Si usa come segnaposto di
 * tabelle ed elenchi o al posto di un contenuto che non c'è ancora.
 *
 * <pre>{@code
 * new EmptyState(Icon.TABLE, title, help)
 *         .keys(null, "⌘↵").action(runLabel, Icon.RUN, this::run);
 * }</pre>
 */
public final class EmptyState extends VBox {
    private final Label title = new Label();
    private final Label text = new Label();
    private final HBox keys = new HBox(4);
    private Pane actions = new FlowPane(8, 8);
    private StackPane badge;

    /**
     * @param icon l'icona, o {@code null}
     * @param title il titolo
     * @param text la riga di aiuto, o {@code null}
     */
    public EmptyState(Icon icon, String title, String text) {
        super(8);
        getStyleClass().add("empty-state");
        setAlignment(Pos.CENTER);
        setFillWidth(false);
        if (icon != null) {
            badge = new StackPane(Icons.get(icon, 22));
            badge.getStyleClass().add("empty-state-icon");
            badge.setMinSize(48, 48);
            badge.setMaxSize(48, 48);
            getChildren().add(badge);
        }
        this.title.getStyleClass().add("empty-state-title");
        this.title.setWrapText(true);
        this.text.getStyleClass().add("empty-state-text");
        this.text.setWrapText(true);
        this.text.setMaxWidth(360);
        this.title.setMaxWidth(360);
        this.title.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        this.text.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        keys.getStyleClass().add("empty-state-keys");
        keys.setAlignment(Pos.CENTER);
        FlowPane flow = (FlowPane) actions;
        flow.getStyleClass().add("empty-state-actions");
        flow.setAlignment(Pos.CENTER);
        flow.setPrefWrapLength(360);
        getChildren().addAll(this.title, this.text, keys, actions);
        setTitle(title);
        setText(text);
        show(keys, false);
        show(actions, false);
    }

    /** Cambia il titolo. */
    public void setTitle(String value) {
        title.setText(value);
    }

    /** Cambia la riga di aiuto; {@code null} o vuota la nasconde. */
    public void setText(String value) {
        text.setText(value == null ? "" : value);
        show(text, value != null && !value.isBlank());
    }

    /**
     * Mostra i tasti di una scorciatoia, come tasti disegnati.
     *
     * @param label che cosa fanno, prima dei tasti (per esempio «Esegui con»), o {@code null}
     * @param combination la combinazione già nel testo del sistema (per esempio «⌘↵» o «Ctrl+Invio»)
     */
    public EmptyState keys(String label, String combination) {
        keys.getChildren().clear();
        if (label != null && !label.isBlank()) {
            Label l = new Label(label);
            l.getStyleClass().add("empty-state-text");
            keys.getChildren().add(l);
        }
        Label cap = new Label(combination);
        cap.getStyleClass().add("kbd");
        keys.getChildren().add(cap);
        show(keys, combination != null && !combination.isBlank());
        return this;
    }

    /**
     * Aggiunge un pulsante. Il primo è quello principale.
     *
     * @param label il testo
     * @param icon l'icona, o {@code null}
     * @param run che cosa fa
     */
    public EmptyState action(String label, Icon icon, Runnable run) {
        Button b = new Button(label);
        if (icon != null) {
            Icons.with(b, icon);
        }
        if (actions.getChildren().isEmpty()) {
            b.getStyleClass().add("accent");
        }
        b.setOnAction(e -> run.run());
        if (actions instanceof VBox) {
            b.setMaxWidth(Double.MAX_VALUE);
        }
        actions.getChildren().add(b);
        show(actions, true);
        return this;
    }

    /** Toglie i pulsanti. */
    public EmptyState clearActions() {
        actions.getChildren().clear();
        show(actions, false);
        return this;
    }

    /** Mostra o nasconde pulsanti e tasti, per esempio quando non si possono usare. */
    public void setActionsVisible(boolean visible) {
        show(actions, visible && !actions.getChildren().isEmpty());
        show(keys, visible && !keys.getChildren().isEmpty());
    }

    /**
     * I pulsanti uno sotto l'altro, della stessa larghezza: per i pannelli
     * stretti come il navigator.
     */
    public EmptyState vertical() {
        if (actions instanceof VBox) {
            return this;
        }
        VBox column = new VBox(8);
        column.getStyleClass().add("empty-state-actions");
        column.setAlignment(Pos.CENTER);
        column.setFillWidth(true);
        column.getChildren().setAll(List.copyOf(actions.getChildren()));
        column.getChildren().forEach(n -> ((Region) n).setMaxWidth(Double.MAX_VALUE));
        int at = getChildren().indexOf(actions);
        getChildren().set(at, column);
        column.setVisible(actions.isVisible());
        column.setManaged(actions.isManaged());
        actions = column;
        return this;
    }

    /** Un segnaposto più piccolo, per elenchi e pannelli stretti. */
    public EmptyState compact() {
        if (!getStyleClass().contains("compact")) {
            getStyleClass().add("compact");
        }
        return this;
    }

    /** I pulsanti, per le prove. */
    public List<Button> buttons() {
        return actions.getChildren().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
    }

    /** Con i pulsanti si adatta a ogni altezza: il minimo di prima lo faceva uscire dal riquadro. */
    @Override
    protected double computeMinHeight(double width) {
        return actions.isManaged() ? 0 : super.computeMinHeight(width);
    }

    /**
     * In un riquadro basso i pulsanti restano interi: si tolgono, uno alla volta e per intero, l'icona,
     * la riga di aiuto, i tasti e il titolo. Se non ci stanno nemmeno i pulsanti, si tolgono quelli.
     */
    @Override
    protected void layoutChildren() {
        List<Node> shown = new ArrayList<>(getManagedChildren());
        shown.forEach(n -> n.setVisible(true));
        double width = getWidth() - getInsets().getLeft() - getInsets().getRight();
        if (!actions.isManaged() || height(shown, width) <= getHeight() - getInsets().getTop()
                - getInsets().getBottom()) {
            super.layoutChildren();
            return;
        }
        List<Node> extra = new ArrayList<>(List.of(text, keys, title));
        if (badge != null) {
            extra.addFirst(badge);
        }
        if (height(actions, width) > getHeight()) {
            extra.addFirst(actions);
        }
        for (Node n : extra) {
            // Qui il margine del riquadro non serve: è spazio per i pulsanti.
            if (height(shown, width) > getHeight() && shown.remove(n)) {
                n.setVisible(false);
            }
        }
        double y = Math.max(0, (getHeight() - height(shown, width)) / 2);
        for (Node n : shown) {
            double h = height(n, width);
            layoutInArea(n, getInsets().getLeft(), y, width, h, 0, Insets.EMPTY, false, true, HPos.CENTER, VPos.TOP);
            y += h + getSpacing();
        }
    }

    private double height(List<Node> nodes, double width) {
        return nodes.stream().mapToDouble(n -> height(n, width)).sum() + getSpacing() * Math.max(0, nodes.size() - 1);
    }

    /** Quanto è alto un elemento intero, con le righe andate a capo in quella larghezza. */
    private static double height(Node n, double width) {
        double w = Math.min(width, n.prefWidth(-1));
        return Math.max(n.minHeight(w), n.prefHeight(w));
    }

    private static void show(Node n, boolean visible) {
        n.setVisible(visible);
        n.setManaged(visible);
    }
}
