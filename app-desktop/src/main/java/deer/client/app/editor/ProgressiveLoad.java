package deer.client.app.editor;

import java.util.Collection;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import javafx.animation.AnimationTimer;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.ReadOnlyStyledDocument;
import org.fxmisc.richtext.model.TextOps;

/**
 * Un testo lungo che entra nell'editor a pezzi. Costruire il
 * documento di RichTextFX di uno script da 10 MB costa da solo più di un
 * fotogramma, e a 50 MB qualche centinaio di millisecondi: fatto tutto
 * insieme sul thread JavaFX è un blocco unico. Qui il primo pezzo entra
 * subito; gli altri si costruiscono in background, divisi a fine riga, e il
 * thread JavaFX li aggiunge in coda finché in un fotogramma resta tempo.
 *
 * <p>Il documento finale è quello di {@link PlainDocument#of}: un pezzo
 * finisce dopo un {@code \n}, o, in una riga più lunga di un pezzo, mai fra
 * {@code \r} e {@code \n}. Durante il caricamento l'area non si modifica a
 * mano; chi deve leggere o salvare il testo intero chiama {@link #finish()}.
 */
final class ProgressiveLoad {
    /** Sotto questa lunghezza il testo entra in un colpo solo, come prima. */
    static final int THRESHOLD = 256 * 1024;
    /** Caratteri per pezzo: costruirne uno costa circa un millisecondo. */
    static final int PIECE = 128 * 1024;
    /** Quanto del fotogramma può andare alle aggiunte. */
    private static final long BUDGET_NANOS = 6_000_000;

    private record Piece(int end, ReadOnlyStyledDocument<Collection<String>, String, Collection<String>> doc) {}

    private final CodeArea area;
    private final String text;
    private final Runnable done;
    private final Collection<String> paragraphStyle;
    private final Collection<String> style;
    private final TextOps<String, Collection<String>> ops;
    private final ConcurrentLinkedQueue<Piece> ready = new ConcurrentLinkedQueue<>();
    private final AnimationTimer timer;
    /** Fin dove il testo è nell'area. */
    private int loaded;
    private volatile boolean stopped;
    private boolean appending;

    private ProgressiveLoad(CodeArea area, String text, Runnable done) {
        this.area = area;
        this.text = text;
        this.done = done;
        this.paragraphStyle = area.getParagraphStyleForInsertionAt(0);
        this.style = area.getTextStyleForInsertionAt(0);
        this.ops = area.getSegOps();
        this.timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                drain();
            }
        };
    }

    /**
     * Mette {@code text} al posto del testo dell'area: subito se è corto,
     * altrimenti il primo pezzo subito e il resto nei fotogrammi seguenti.
     *
     * @param area l'area, sul thread JavaFX
     * @param text il testo
     * @param background dove si costruiscono i pezzi
     * @param done chiamato sul thread JavaFX quando tutto il testo è entrato
     * @return il caricamento in corso, o {@code null} se il testo è già tutto nell'area
     */
    static ProgressiveLoad start(CodeArea area, String text, Executor background, Runnable done) {
        if (text.length() <= THRESHOLD || background == null) {
            PlainDocument.replaceAll(area, text);
            return null;
        }
        ProgressiveLoad load = new ProgressiveLoad(area, text, done);
        int first = cut(text, 0, PIECE);
        load.appending = true;
        PlainDocument.replaceAll(area, text.substring(0, first));
        load.appending = false;
        load.loaded = first;
        background.execute(() -> load.build(first));
        load.timer.start();
        return load;
    }

    /** @return vero mentre l'area cambia per mano di questo caricamento */
    boolean appending() {
        return appending;
    }

    /** @return tutto il testo da caricare */
    String text() {
        return text;
    }

    /** Aggiunge subito, sul thread JavaFX, ciò che manca. */
    void finish() {
        if (stopped) {
            return;
        }
        stop();
        Piece next;
        while ((next = ready.poll()) != null) {
            append(next);
        }
        if (loaded < text.length()) {
            append(new Piece(text.length(), PlainDocument.of(text.substring(loaded), paragraphStyle, style, ops)));
        }
        done.run();
    }

    /** Smette di caricare: il resto del testo non entra più (l'area riceve un altro testo). */
    void stop() {
        stopped = true;
        timer.stop();
    }

    private void build(int from) {
        int start = from;
        while (start < text.length() && !stopped) {
            int end = cut(text, start, PIECE);
            ready.add(new Piece(end, PlainDocument.of(text.substring(start, end), paragraphStyle, style, ops)));
            start = end;
        }
    }

    private void drain() {
        if (stopped) {
            return;
        }
        long t0 = System.nanoTime();
        Piece next;
        while (System.nanoTime() - t0 < BUDGET_NANOS && (next = ready.poll()) != null) {
            append(next);
        }
        if (loaded == text.length()) {
            stop();
            done.run();
        }
    }

    private void append(Piece piece) {
        int length = area.getLength();
        boolean follow = area.getCaretPosition() == length && area.getAnchor() == length;
        appending = true;
        try {
            if (follow) {
                // Come replaceText: il cursore resta in fondo al testo.
                area.replace(length, length, piece.doc());
            } else {
                area.getContent().replace(length, length, piece.doc());
            }
        } finally {
            appending = false;
        }
        loaded = piece.end();
    }

    /**
     * Dove finisce il pezzo che parte da {@code start}: dopo l'ultimo
     * {@code \n} entro {@code piece} caratteri, o, se non ce n'è, a
     * {@code piece} caratteri senza separare {@code \r} da {@code \n}.
     */
    static int cut(String text, int start, int piece) {
        int limit = start + piece;
        if (limit >= text.length()) {
            return text.length();
        }
        int newline = text.lastIndexOf('\n', limit - 1);
        if (newline >= start) {
            return newline + 1;
        }
        return text.charAt(limit - 1) == '\r' && text.charAt(limit) == '\n' ? limit + 1 : limit;
    }
}
