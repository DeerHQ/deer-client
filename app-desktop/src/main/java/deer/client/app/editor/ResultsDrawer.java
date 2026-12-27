package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.Lazy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.SplitPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.shape.SVGPath;
import javafx.util.Duration;

/**
 * Il cassetto a destra della griglia: un solo pannello alla volta (Valore,
 * Calcola, Colonne, Raggruppa, Riferimenti, Grafico, Pivot, Mappa), scelto
 * con i segmenti in alto. Ogni pannello ha la sua proprietà «aperto»: aprirne
 * uno chiude gli altri. La larghezza scelta trascinando il divisore vale per
 * tutte le griglie e resta fra un avvio e l'altro.
 */
final class ResultsDrawer extends BorderPane {
    private static final double MIN_WIDTH = DrawerWidth.MIN;

    /** Un pannello: il contenuto nasce la prima volta che il pannello si apre. */
    private record Entry(BooleanProperty open, Lazy<Node> content, ToggleButton segment, String name) {}

    /** Il pannello aperto: se è più largo del cassetto si taglia a destra, invece di uscire dai bordi. */
    private final Holder holder = new Holder();

    /** Tiene il pannello alla larghezza del cassetto, o alla sua minima se è più larga, e lo ritaglia. */
    private static final class Holder extends Region {
        private Node content;

        Holder() {
            javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle();
            clip.widthProperty().bind(widthProperty());
            clip.heightProperty().bind(heightProperty());
            setClip(clip);
            getStyleClass().add("drawer-body");
        }

        Node getContent() {
            return content;
        }

        void setContent(Node node) {
            content = node;
            if (node == null) {
                getChildren().clear();
            } else {
                getChildren().setAll(node);
            }
        }

        @Override
        protected void layoutChildren() {
            if (content != null) {
                double w = Math.max(getWidth(), content.minWidth(-1));
                content.resizeRelocate(0, 0, w, getHeight());
            }
        }

        @Override
        protected double computeMinWidth(double height) {
            return 0;
        }

        @Override
        protected double computeMinHeight(double width) {
            return 0;
        }

        @Override
        protected double computePrefWidth(double height) {
            return content == null ? 0 : content.prefWidth(height);
        }

        @Override
        protected double computePrefHeight(double width) {
            return content == null ? 0 : content.prefHeight(width);
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final HBox segments = new HBox();
    private final Runnable onChange;
    private final PauseTransition save = new PauseTransition(Duration.millis(600));
    private boolean switching;
    private boolean placing;
    private SplitPane split;

    /** @param onChange chi ridispone la vista quando si apre, si cambia o si chiude un pannello */
    ResultsDrawer(Runnable onChange) {
        this.onChange = onChange;
        getStyleClass().add("results-drawer");
        setMinWidth(MIN_WIDTH);
        segments.getStyleClass().add("drawer-segments");
        segments.setAlignment(Pos.CENTER_LEFT);
        Button close = new Button();
        Icons.only(close, Icon.CLOSE, I18n.t("grid.drawer.close"));
        close.getStyleClass().add("drawer-close");
        close.setOnAction(e -> closeAll());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(6, segments, spacer, close);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("drawer-header");
        setTop(header);
        setCenter(holder);
        save.setOnFinished(e -> DrawerWidth.current().save());
    }

    /**
     * Aggiunge un pannello.
     *
     * @param open la proprietà che lo apre e lo chiude (un pulsante, una voce di menu)
     * @param icon l'icona del segmento
     * @param name il nome, per il suggerimento e il lettore di schermo
     * @param content chi costruisce il pannello, la prima volta che si apre
     * @param available se il segmento si vede; {@code null} sempre
     */
    void add(BooleanProperty open, Node icon, String name, Supplier<? extends Node> content,
            ObservableBooleanValue available) {
        ToggleButton segment = new ToggleButton();
        segment.setGraphic(icon);
        segment.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        segment.getStyleClass().addAll("icon-button", "drawer-segment");
        segment.setTooltip(new javafx.scene.control.Tooltip(name));
        segment.setAccessibleText(name);
        segment.selectedProperty().bindBidirectional(open);
        if (available != null) {
            segment.visibleProperty().bind(available);
            segment.managedProperty().bind(available);
        }
        Entry entry = new Entry(open, new Lazy<>(content), segment, name);
        entries.add(entry);
        segments.getChildren().add(segment);
        open.addListener((o, was, now) -> {
            if (switching) {
                return;
            }
            switching = true;
            try {
                if (now) {
                    for (Entry other : entries) {
                        if (other != entry) {
                            other.open().set(false);
                        }
                    }
                }
            } finally {
                switching = false;
            }
            onChange.run();
        });
    }

    /** Un'icona disegnata qui, per i pannelli che non hanno un'icona fra quelle comuni. */
    static Node icon(String name, String... paths) {
        Group shapes = new Group();
        for (String d : paths) {
            SVGPath path = new SVGPath();
            path.setContent(d);
            path.getStyleClass().add("icon-stroke");
            shapes.getChildren().add(path);
        }
        Pane box = new Pane(shapes);
        box.getStyleClass().addAll("icon", "icon-" + name);
        box.setMinSize(Icons.SIZE, Icons.SIZE);
        box.setPrefSize(Icons.SIZE, Icons.SIZE);
        box.setMaxSize(Icons.SIZE, Icons.SIZE);
        box.setMouseTransparent(true);
        return box;
    }

    /** Il pannello aperto, o {@code null} se il cassetto è chiuso. */
    Node active() {
        for (Entry e : entries) {
            if (e.open().get()) {
                Node content = e.content().get();
                if (holder.getContent() != content) {
                    holder.setContent(content);
                }
                return content;
            }
        }
        holder.setContent(null);
        return null;
    }

    /** Vero se un pannello è aperto. */
    boolean isOpen() {
        return entries.stream().anyMatch(e -> e.open().get());
    }

    /** Chiude il pannello aperto. */
    void closeAll() {
        for (Entry e : entries) {
            e.open().set(false);
        }
    }

    /**
     * Mette il cassetto nel divisore, alla larghezza ricordata, e da lì in poi
     * ricorda la larghezza che l'utente sceglie trascinando.
     */
    void placeIn(SplitPane body) {
        SplitPane.setResizableWithParent(this, false);
        if (split != body) {
            split = body;
            body.widthProperty().addListener((o, a, b) -> {
                if (body.getItems().contains(this) && a.doubleValue() <= 0) {
                    applyWidth();
                }
            });
        }
        applyWidth();
        CompletableFuture<?> loading = DrawerWidth.current().loading();
        if (!loading.isDone()) {
            Fx.onWhileAlive(loading, this, (drawer, done) -> drawer.applyWidth(), (drawer, e) -> { });
        }
        if (!body.getDividers().isEmpty()) {
            body.getDividers().getLast().positionProperty().addListener((o, a, b) -> remember());
        }
    }

    private void applyWidth() {
        double total = split.getWidth();
        if (total <= 0 || split.getDividers().isEmpty()) {
            return;
        }
        double w = Math.max(MIN_WIDTH, Math.min(DrawerWidth.current().get(), total * 0.7));
        placing = true;
        try {
            split.setDividerPositions(1 - w / total);
        } finally {
            placing = false;
        }
    }

    private void remember() {
        if (placing || split == null || !split.getItems().contains(this) || split.getWidth() <= 0
                || split.getDividers().isEmpty()) {
            return;
        }
        double w = split.getWidth() * (1 - split.getDividers().getLast().getPosition());
        if (w >= MIN_WIDTH && Math.abs(w - DrawerWidth.current().get()) > 1) {
            DrawerWidth.current().choose(Math.round(w));
            save.playFromStart();
        }
    }

}
