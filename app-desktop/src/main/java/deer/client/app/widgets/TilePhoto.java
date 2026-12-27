package deer.client.app.widgets;

import deer.client.app.Fx;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Paint;
import javafx.scene.transform.Transform;

/**
 * Fotografa un nodo grande un pezzo alla volta, sul thread JavaFX, che ogni
 * pochi millisecondi torna a disegnare e a rispondere. In un colpo solo
 * un diagramma di 200 tabelle lo ferma per centinaia di millisecondi.
 *
 * <p>Il nodo non deve cambiare fino alla fine, né stare in una finestra:
 * JavaFX ridisegna tutta la finestra di un nodo dopo ogni foto.
 */
final class TilePhoto {
    /** Il lato di un pezzo, in pixel. */
    static final int TILE = 1024;
    /** Dopo quanto si lascia il thread JavaFX. */
    private static final long BUDGET_NANOS = 10_000_000;

    /**
     * Che cosa si fotografa.
     *
     * @param node il nodo
     * @param area la parte da fotografare, in pixel interi dell'immagine
     * @param scale quanti pixel per ogni unità del nodo
     * @param fill lo sfondo
     * @param ready prepara una parte del nodo, nelle sue coordinate; se risponde falso si
     *     richiama al fotogramma dopo
     */
    record Subject(Node node, Rectangle2D area, double scale, Paint fill, Predicate<Rectangle2D> ready) {}

    /** Le foto cominciate e non finite. Si legge e si cambia sul thread JavaFX. */
    private static final Set<TilePhoto> RUNNING = new LinkedHashSet<>();

    private final int tile;
    private final CompletableFuture<PngWriter.Pixels> done = new CompletableFuture<>();
    private Runnable next;
    private boolean hurried;
    private Subject subject;
    private int width;
    private int height;
    private int[] argb;
    private int left;
    private int top;

    private TilePhoto(int tile) {
        this.tile = tile;
    }

    /**
     * Comincia dal prossimo fotogramma. Si chiama sul thread JavaFX.
     *
     * @param subject che cosa si fotografa, chiesto una volta prima del primo pezzo
     * @param tile il lato di un pezzo, in pixel
     */
    static CompletableFuture<PngWriter.Pixels> take(Supplier<Subject> subject, int tile) {
        TilePhoto photo = new TilePhoto(tile);
        RUNNING.add(photo);
        photo.later(() -> photo.start(subject.get()));
        return photo.done;
    }

    /**
     * Finisce le foto cominciate senza lasciare il thread JavaFX: chi lo ferma
     * per aspettare i loro file, come la chiusura dell'app, non le vedrebbe
     * andare avanti.
     *
     * @param limit dopo quanto si smette; una foto non finita continua ai prossimi fotogrammi
     */
    static void finish(Duration limit) {
        long end = System.nanoTime() + limit.toNanos();
        for (TilePhoto photo : List.copyOf(RUNNING)) {
            photo.hurried = true;
            while (!photo.done.isDone() && System.nanoTime() < end) {
                photo.step();
            }
            photo.hurried = false;
        }
    }

    private void later(Runnable step) {
        next = step;
        // Quando si ha fretta c'è già chi aspetta il fotogramma dopo.
        if (!hurried) {
            Fx.afterFrame(this::step);
        }
    }

    private void step() {
        if (done.isDone()) {
            return;
        }
        try {
            next.run();
        } catch (RuntimeException | OutOfMemoryError e) {
            done.completeExceptionally(e);
        }
        if (done.isDone()) {
            RUNNING.remove(this);
        }
    }

    private void start(Subject subject) {
        this.subject = subject;
        width = (int) subject.area().getWidth();
        height = (int) subject.area().getHeight();
        argb = new int[Math.multiplyExact(width, height)];
        later(this::some);
    }

    private void some() {
        long start = System.nanoTime();
        while (top < height) {
            if (!next() || System.nanoTime() - start > BUDGET_NANOS) {
                later(this::some);
                return;
            }
        }
        done.complete(new PngWriter.Pixels(width, height, argb));
    }

    /** @return falso se il nodo non è ancora pronto */
    private boolean next() {
        double k = subject.scale();
        double x = subject.area().getMinX() + left;
        double y = subject.area().getMinY() + top;
        int w = Math.min(tile, width - left);
        int h = Math.min(tile, height - top);
        if (!subject.ready().test(new Rectangle2D(x / k, y / k, w / k, h / k))) {
            return false;
        }
        SnapshotParameters params = new SnapshotParameters();
        params.setFill(subject.fill());
        params.setTransform(Transform.scale(k, k));
        params.setViewport(new Rectangle2D(x, y, w, h));
        WritableImage image = subject.node().snapshot(params, null);
        image.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, top * width + left, width);
        left += w;
        if (left == width) {
            left = 0;
            top += h;
        }
        return true;
    }
}
