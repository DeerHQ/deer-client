package deer.client.app.ui;

import java.util.ArrayList;
import java.util.List;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * Le immagini di cache dei nodi di un contenuto chiuso.
 *
 * <p>JavaFX tiene un'immagine del nodo che ha la cache accesa
 * ({@link Node#setCache}), e la accende da solo sull'area visibile di ogni
 * {@code ScrollPane}. L'immagine torna a JavaFX solo quando la cache si
 * spegne mentre il nodo è in una scena: se il nodo esce dalla scena con la
 * cache accesa, l'immagine resta impegnata finché la JVM non ha bisogno di
 * memoria. Con il disegno software è un array grande quanto l'area: qualche
 * megabyte per ogni scheda chiusa.
 *
 * <p>Una scheda chiusa passa da {@link #release}; una finestra che si chiude,
 * di dialogo o a parte, da {@link #install}.
 */
public final class NodeCaches {
    /** Nelle proprietà di una finestra: la finestra è già seguita. */
    private static final Object WATCHED = new Object();
    /** Nelle proprietà di una finestra nascosta: i nodi a cui è stata spenta la cache. */
    private static final Object TURNED_OFF = new Object();
    private static boolean installed;

    private NodeCaches() {}

    /**
     * Da qui in poi ogni finestra che si chiude restituisce le immagini di
     * cache del suo contenuto: quelle aperte adesso e quelle che si
     * apriranno, di dialogo o a parte. Menu e suggerimenti no. Va chiamato
     * sul thread dell'interfaccia; la seconda volta non fa niente.
     */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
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

    /** Segue una finestra: alla chiusura le sue cache si spengono, se torna si riaccendono. */
    static void watch(Window window) {
        if (!(window instanceof Stage) || window.getProperties().putIfAbsent(WATCHED, Boolean.TRUE) != null) {
            return;
        }
        // WINDOW_HIDING arriva prima che la scena lasci lo schermo: JavaFX può ancora allineare i nodi.
        window.addEventHandler(WindowEvent.WINDOW_HIDING, e -> hiding(window));
        window.addEventHandler(WindowEvent.WINDOW_SHOWING, e -> showing(window));
    }

    /**
     * La finestra si sta chiudendo: spegne le cache del suo contenuto e fa
     * allineare subito i nodi a JavaFX, che così riprende le immagini. Se la
     * finestra torna ({@link #showing}) le cache si riaccendono.
     *
     * @return quanti nodi avevano la cache accesa
     */
    static int hiding(Window window) {
        Scene scene = window.getScene();
        if (scene == null || scene.getRoot() == null) {
            return 0;
        }
        List<Node> cached = turnOffAll(scene.getRoot());
        if (cached.isEmpty()) {
            return 0;
        }
        window.getProperties().put(TURNED_OFF, cached);
        sync(scene.getRoot());
        return cached.size();
    }

    /** La finestra torna: riaccende le cache spente alla chiusura, sui nodi che sono ancora suoi. */
    static void showing(Window window) {
        if (window.getProperties().remove(TURNED_OFF) instanceof List<?> cached) {
            List<Node> nodes = new ArrayList<>();
            for (Object o : cached) {
                if (o instanceof Node n) {
                    nodes.add(n);
                }
            }
            turnOn(nodes, window.getScene());
        }
    }

    /**
     * Spegne la cache dei nodi che l'hanno accesa, da {@code root} in giù, e
     * li restituisce: per riaccenderla con {@link #turnOn}.
     */
    static List<Node> turnOffAll(Node root) {
        List<Node> cached = new ArrayList<>();
        collect(root, cached);
        cached.forEach(n -> n.setCache(false));
        return cached;
    }

    /** Riaccende la cache dei nodi che sono ancora nella scena data. */
    static void turnOn(List<Node> cached, Scene scene) {
        for (Node n : cached) {
            if (n.getScene() == scene) {
                n.setCache(true);
            }
        }
    }

    private static void collect(Node root, List<Node> cached) {
        if (root.isCache()) {
            cached.add(root);
        }
        if (root instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                collect(child, cached);
            }
        }
    }

    /**
     * Fa allineare a JavaFX i nodi della scena senza aspettare un fotogramma:
     * una fotografia lo fa prima di disegnare. Di un solo punto, perché il
     * disegno non serve.
     */
    private static void sync(Node root) {
        SnapshotParameters one = new SnapshotParameters();
        one.setViewport(new Rectangle2D(0, 0, 1, 1));
        try {
            root.snapshot(one, null);
        } catch (RuntimeException e) {
            // Senza fotografia le immagini restano a JavaFX finché la JVM non ha bisogno di memoria: come prima.
        }
    }

    /**
     * Spegne la cache dei nodi che l'hanno accesa, da {@code root} in giù.
     *
     * @return quanti nodi l'avevano accesa
     */
    public static int turnOff(Node root) {
        int found = 0;
        if (root.isCache()) {
            root.setCache(false);
            found++;
        }
        if (root instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                found += turnOff(child);
            }
        }
        return found;
    }

    /**
     * Restituisce a JavaFX le immagini di cache di un contenuto uscito dalla
     * scena: spegne le cache e tiene il contenuto in {@code park}, che non si
     * vede, per un fotogramma, il tempo che JavaFX se ne accorga (allinea i
     * suoi nodi solo se sono in una scena e non sono nascosti). Non fa
     * niente se nessun nodo ha la cache accesa, se il contenuto è in una
     * scena o se la finestra non è mostrata.
     *
     * @param content il contenuto di una scheda chiusa
     * @param park un contenitore nella scena, fatto da {@link #park()}
     */
    public static void release(Node content, Pane park) {
        Scene scene = park.getScene();
        if (content == null || content.getScene() != null || scene == null || scene.getWindow() == null
                || !scene.getWindow().isShowing() || turnOff(content) == 0) {
            return;
        }
        park.getChildren().add(content);
        Runnable[] synced = new Runnable[1];
        synced[0] = () -> {
            scene.removePostLayoutPulseListener(synced[0]);
            // Dopo questo fotogramma: JavaFX allinea i nodi dopo il layout, prima di disegnare.
            Platform.runLater(() -> park.getChildren().remove(content));
        };
        scene.addPostLayoutPulseListener(synced[0]);
    }

    /**
     * Un contenitore per {@link #release}: fuori dal layout, non dispone i
     * figli e non li disegna (trasparente e ritagliato a zero).
     */
    public static Pane park() {
        Pane park = new Pane() {
            @Override
            protected void layoutChildren() {
                // I contenuti chiusi restano come sono: stanno qui solo per un fotogramma.
            }
        };
        park.setManaged(false);
        // Non setVisible(false): JavaFX non allinea i nodi invisibili, e la cache resterebbe impegnata.
        park.setOpacity(0);
        park.setClip(new javafx.scene.shape.Rectangle(0, 0));
        park.setMouseTransparent(true);
        park.setFocusTraversable(false);
        return park;
    }
}
