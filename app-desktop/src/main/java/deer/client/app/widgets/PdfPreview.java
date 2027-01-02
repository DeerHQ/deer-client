package deer.client.app.widgets;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.WholeButtons;
import deer.client.app.widgets.pdf.PdfFile;
import deer.client.app.widgets.pdf.PdfPage;
import deer.client.app.widgets.pdf.PdfProblem;
import java.nio.IntBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/**
 * Le pagine di un PDF, una per volta: avanti e indietro, adatta alla larghezza,
 * ingrandimento. La lettura e il disegno stanno su {@link PreviewThread};
 * quando si sceglie un altro valore, o un'altra pagina, quello in corso si
 * ferma. In memoria c'è solo la pagina che si vede.
 */
public final class PdfPreview extends BorderPane {
    /** Pixel dello schermo per un punto del PDF, al 100%. */
    private static final double FULL_SIZE = 96.0 / 72;
    private static final double STEP = 1.25;
    private static final double MIN_ZOOM = 0.25;
    private static final double MAX_ZOOM = 5;

    private final Button previous = button(Icon.CHEVRON_LEFT, "widgets.pdf.previous");
    private final Button next = button(Icon.CHEVRON_RIGHT, "widgets.pdf.next");
    private final Button zoomOut = button(Icon.ZOOM_OUT, "widgets.er.zoomOut");
    private final Button zoomIn = button(Icon.ZOOM_IN, "widgets.er.zoomIn");
    private final Button fitWidth = button(Icon.FIT, "widgets.pdf.fitWidth");
    private final Label position = new Label();
    private final Label message = new Label();
    private final ImageView view = new ImageView();
    private final StackPane holder = new StackPane(view, message);
    private final ScrollPane scroll = new ScrollPane(holder);
    /** Il riquadro cambia largo molte volte mentre si trascina: si ridisegna quando si ferma. */
    private final PauseTransition resized = new PauseTransition(Duration.millis(200));
    private Consumer<PdfProblem.Kind> onUnreadable = kind -> { };
    private Open open;
    private PdfPage shown;
    private int page;
    private boolean fit = true;
    private double zoom = 1;
    private double drawnFor;
    /** Le classi dell'ultimo errore, per {@link #state}: un messaggio può contenere pezzi del PDF. */
    private String lastError = "";

    /** Il PDF aperto. Lo disegna {@link PreviewThread}. */
    private static final class Open {
        final byte[] bytes;
        /** Il file aperto, se nessuno lo sta usando o se lo usa {@code drawing}. */
        private PdfFile file;
        /** Chi disegna adesso. Se è ancora qui al disegno dopo, è un thread abbandonato: il file è suo. */
        private Thread drawing;
        /** L'ultima pagina chiesta: un disegno con un numero più vecchio si ferma; -1 quando il PDF si chiude. */
        volatile int wanted;

        Open(byte[] bytes) {
            this.bytes = bytes;
        }

        PdfPage draw(int page, double width, int request) throws PdfProblem {
            Thread me = Thread.currentThread();
            PdfFile mine;
            synchronized (this) {
                if (drawing != null) {
                    file = null;
                }
                drawing = me;
                mine = file;
            }
            try {
                if (mine == null) {
                    mine = PdfFile.open(bytes, () -> wanted != request);
                    synchronized (this) {
                        if (drawing == me) {
                            file = mine;
                        }
                    }
                }
                return mine.render(page, width, () -> wanted != request);
            } finally {
                boolean unused;
                synchronized (this) {
                    unused = drawing != me || wanted == -1;
                    if (drawing == me) {
                        drawing = null;
                        file = unused ? null : file;
                    }
                }
                if (unused && mine != null) {
                    mine.close();
                }
            }
        }

        synchronized boolean isDrawing() {
            return drawing != null;
        }

        void close() {
            wanted = -1;
            PreviewThread.run(() -> {
                PdfFile idle;
                synchronized (this) {
                    // Se qualcuno disegna ancora, chiude lui quando torna.
                    idle = drawing == null ? file : null;
                    file = drawing == null ? null : file;
                }
                if (idle != null) {
                    idle.close();
                }
                return null;
            }, () -> false);
        }
    }

    public PdfPreview() {
        getStyleClass().add("pdf-preview");
        previous.setOnAction(e -> goTo(page - 1));
        next.setOnAction(e -> goTo(page + 1));
        zoomOut.setOnAction(e -> zoomTo(currentZoom() / STEP));
        zoomIn.setOnAction(e -> zoomTo(currentZoom() * STEP));
        fitWidth.setOnAction(e -> fitWidth());
        position.getStyleClass().add("pdf-position");
        var tools = WholeButtons.row(previous, position, next, zoomOut, zoomIn, fitWidth);
        tools.getStyleClass().add("pdf-tools");
        setTop(tools);

        view.setPreserveRatio(true);
        view.setSmooth(true);
        message.setWrapText(true);
        message.getStyleClass().add("value-info");
        holder.getStyleClass().add("value-image-holder");
        scroll.getStyleClass().add("value-image");
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        // Uno ScrollPane da solo si salta con Tab: senza, i tasti della pagina vorrebbero prima un clic.
        scroll.setFocusTraversable(true);
        // Sempre presente: se comparisse con la pagina, la pagina si stringerebbe e si ridisegnerebbe.
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.ALWAYS);
        scroll.addEventFilter(KeyEvent.KEY_PRESSED, this::key);
        scroll.viewportBoundsProperty().addListener((o, a, b) -> {
            if (open != null && fit && Math.abs(displayWidth() - drawnFor) > 1) {
                if (shown == null) {
                    draw();
                } else {
                    view.setFitWidth(displayWidth());
                    resized.playFromStart();
                }
            }
        });
        resized.setOnFinished(e -> {
            if (open != null && fit && Math.abs(displayWidth() - drawnFor) > 1) {
                draw();
            }
        });
        setCenter(scroll);
        update();
    }

    private static Button button(Icon icon, String key) {
        Button b = new Button(I18n.t(key));
        Icons.only(b, icon, I18n.t(key));
        return b;
    }

    /** Chi riceve il motivo quando il PDF non si apre, o non se ne disegna nemmeno la prima pagina. */
    void setOnUnreadable(Consumer<PdfProblem.Kind> onUnreadable) {
        this.onUnreadable = onUnreadable;
    }

    /** Mostra un PDF dalla prima pagina; lo stesso già aperto resta dov'è. */
    public void show(byte[] bytes) {
        if (open != null && open.bytes == bytes) {
            return;
        }
        close();
        lastError = "";
        open = new Open(bytes);
        draw();
    }

    /** Ferma il disegno e lascia andare il PDF. */
    public void close() {
        resized.stop();
        if (open != null) {
            open.close();
            open = null;
        }
        shown = null;
        page = 0;
        fit = true;
        zoom = 1;
        drawnFor = 0;
        view.setImage(null);
        update();
    }

    /** Quante pagine ha il PDF; 0 finché non se n'è vista una. */
    public int pages() {
        return shown == null ? 0 : shown.pages();
    }

    /** La pagina scelta, da uno. */
    public int page() {
        return page + 1;
    }

    /** L'immagine della pagina scelta, o {@code null} se non è ancora disegnata. */
    public Image image() {
        return shown != null && shown.index() == page && !message.isVisible() ? view.getImage() : null;
    }

    /** Che cosa sta facendo, su una riga: per le prove, quando una pagina non arriva. */
    public String state() {
        return "byte=" + (open == null ? "chiuso" : String.valueOf(open.bytes.length))
                + " pagina=" + page() + "/" + pages() + " disegnata=" + (image() != null)
                + " richiesta=" + (open == null ? 0 : open.wanted)
                + " disegno in corso=" + (open != null && open.isDrawing()) + " thread occupati=" + PreviewThread.crowded()
                + " riquadro=" + Math.round(scroll.getViewportBounds().getWidth()) + "x"
                + Math.round(scroll.getViewportBounds().getHeight()) + " scorrimento=" + scroll.getVvalue()
                + " messaggio=«" + message.getText() + "» ultimo errore=" + (lastError.isEmpty() ? "nessuno" : lastError);
    }

    private static String classes(Throwable e) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        for (Throwable t = e; t != null && depth < 5; t = t.getCause(), depth++) {
            out.append(depth == 0 ? "" : " < ").append(t.getClass().getName());
        }
        return out.toString();
    }

    /** Va a una pagina, da zero; fuori dal PDF non fa niente. */
    private void goTo(int index) {
        if (shown != null && index >= 0 && index < shown.pages() && index != page) {
            page = index;
            scroll.setVvalue(0);
            draw();
        }
    }

    private void zoomTo(double wanted) {
        if (shown != null) {
            fit = false;
            zoom = Math.clamp(wanted, MIN_ZOOM, MAX_ZOOM);
            view.setFitWidth(displayWidth());
            draw();
        }
    }

    private void fitWidth() {
        if (shown != null) {
            fit = true;
            view.setFitWidth(displayWidth());
            draw();
        }
    }

    private double currentZoom() {
        return shown == null ? 1 : displayWidth() / (shown.points() * FULL_SIZE);
    }

    /** La larghezza della pagina nella finestra. */
    private double displayWidth() {
        if (!fit && shown != null) {
            return shown.points() * FULL_SIZE * zoom;
        }
        return scroll.getViewportBounds().getWidth() - holder.snappedLeftInset() - holder.snappedRightInset();
    }

    private void draw() {
        double width = displayWidth();
        if (width <= 0) {
            // Il pannello non ha ancora una misura: si disegna quando arriva.
            update();
            return;
        }
        resized.stop();
        drawnFor = width;
        Open asked = open;
        int index = page;
        int request = ++asked.wanted;
        double density = getScene() == null || getScene().getWindow() == null ? 1
                : getScene().getWindow().getOutputScaleX();
        double pixels = width * density;
        update();
        CompletableFuture<PdfPage> drawing = PreviewThread.crowded()
                ? CompletableFuture.failedFuture(PdfProblem.busy())
                : PreviewThread.run(() -> asked.draw(index, pixels, request), () -> asked.wanted != request);
        Fx.onWhileAlive(drawing, this,
                (preview, drawn) -> preview.drawn(asked, request, drawn),
                (preview, e) -> preview.failed(asked, request, e));
    }

    private void drawn(Open asked, int request, PdfPage drawn) {
        if (asked != open || request != asked.wanted) {
            return;
        }
        shown = drawn;
        view.setImage(new WritableImage(new PixelBuffer<>(drawn.width(), drawn.height(),
                IntBuffer.wrap(drawn.argb()), PixelFormat.getIntArgbPreInstance())));
        view.setFitWidth(displayWidth());
        update();
    }

    private void failed(Open asked, int request, Throwable e) {
        if (asked != open || request != asked.wanted) {
            return;
        }
        PdfProblem.Kind kind = e instanceof PdfProblem p ? p.kind()
                : e instanceof PreviewThread.Stuck ? PdfProblem.Kind.TOO_SLOW : PdfProblem.Kind.BROKEN;
        lastError = kind + " " + classes(e);
        if (shown == null) {
            close();
            onUnreadable.accept(kind);
            return;
        }
        // Le altre pagine si possono ancora vedere.
        update();
        view.setImage(null);
        say(problem(kind));
    }

    /** Il motivo, da leggere. */
    static String problem(PdfProblem.Kind kind) {
        return switch (kind) {
            case PROTECTED -> I18n.t("widgets.pdf.protected");
            case TOO_LARGE -> I18n.t("widgets.pdf.tooLarge");
            case TOO_SLOW -> I18n.t("widgets.pdf.tooSlow");
            case BUSY -> I18n.t("widgets.pdf.busy");
            case BROKEN, CANCELLED -> I18n.t("widgets.pdf.broken");
        };
    }

    private void say(String text) {
        message.setText(text);
        message.setVisible(!text.isEmpty());
    }

    private void update() {
        int pages = pages();
        previous.setDisable(page <= 0);
        next.setDisable(page >= pages - 1);
        zoomIn.setDisable(shown == null);
        zoomOut.setDisable(shown == null);
        fitWidth.setDisable(shown == null || fit);
        String where = pages == 0 ? "" : I18n.t("widgets.pdf.position", page + 1, pages);
        position.setText(where);
        scroll.setAccessibleText(where.isEmpty() ? "PDF" : "PDF, " + where);
        // La pagina di prima resta sotto l'avviso finché non arriva quella nuova.
        boolean waiting = open != null && (shown == null || shown.index() != page);
        say(waiting ? I18n.t("grid.lob.loading") : "");
        view.setOpacity(waiting ? 0.3 : 1);
    }

    /**
     * Scorre di ciò che si vede, meno un decimo. Lo ScrollPane da solo con Pagina giù va avanti come con la
     * freccia, un decimo di ciò che si vede: per arrivare in fondo servirebbero decine di pressioni.
     *
     * @param direction 1 verso il basso, -1 verso l'alto
     * @return falso se in quella direzione non c'è altro da vedere
     */
    private boolean scrollPage(int direction) {
        double visible = scroll.getViewportBounds().getHeight();
        double hidden = holder.getHeight() - visible;
        double end = direction > 0 ? scroll.getVmax() : scroll.getVmin();
        if (hidden <= 1 || scroll.getVvalue() == end) {
            return false;
        }
        double step = 0.9 * visible / hidden * (scroll.getVmax() - scroll.getVmin());
        scroll.setVvalue(Math.clamp(scroll.getVvalue() + direction * step, scroll.getVmin(), scroll.getVmax()));
        return true;
    }

    /** Pagina su e Pagina giù cambiano pagina quando lo scorrimento è in fondo; più, meno e zero ingrandiscono. */
    private void key(KeyEvent e) {
        if (e.isShortcutDown() || e.isAltDown()) {
            return;
        }
        switch (e.getCode()) {
            case PAGE_DOWN -> {
                if (!scrollPage(1)) {
                    goTo(page + 1);
                }
            }
            case PAGE_UP -> {
                if (!scrollPage(-1)) {
                    goTo(page - 1);
                }
            }
            case PLUS, ADD, EQUALS -> zoomTo(currentZoom() * STEP);
            case MINUS, SUBTRACT -> zoomTo(currentZoom() / STEP);
            case DIGIT0, NUMPAD0 -> fitWidth();
            default -> {
                return;
            }
        }
        e.consume();
    }
}
