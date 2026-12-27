package deer.client.app.editor;

import java.util.Collection;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import javafx.application.Platform;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.StyleSpans;

/**
 * La colorazione dell'editor SQL senza bloccare il thread JavaFX.
 * Ricolora solo il tratto che cambia ({@link StylePatch}). Su un testo lungo
 * calcola gli stili in background e li applica a pezzi, al massimo 8 ms per
 * giro del thread JavaFX. Una modifica del testo arrivata nel frattempo
 * scarta il calcolo vecchio: ne parte uno nuovo con la pausa della scrittura.
 */
final class EditorHighlighter {
    /** Fino a questa lunghezza gli stili si calcolano subito, sul thread JavaFX. */
    static final int SYNC_LIMIT = 100_000;
    /** Caratteri ricolorati in un colpo solo. */
    static final int CHUNK = 16_384;
    /** Tempo massimo di un giro di applicazione sul thread JavaFX. */
    static final long BUDGET_NANOS = 8_000_000L;

    private final CodeArea code;
    private final Executor background;
    private final Runnable afterApply;
    /** Gli stili dell'ultimo testo colorato, applicati o in applicazione. */
    private StyleSpans<Collection<String>> applied;
    /** Il tratto ancora da ricolorare, nel testo di adesso; -1 se nessuno. */
    private int dirtyFrom = -1;
    private int dirtyTo = -1;
    /** Cresce a ogni modifica del testo. */
    private long version;
    /** Cresce a ogni richiesta: una risposta vecchia non si applica. */
    private long requested;

    EditorHighlighter(CodeArea code, Executor background, Runnable afterApply) {
        this.code = code;
        this.background = background;
        this.afterApply = afterApply;
        code.plainTextChanges().subscribe(c -> {
            version++;
            int[] d = StylePatch.dirtyAfter(dirtyFrom, dirtyTo, c.getPosition(), c.getRemoved().length(),
                    c.getInserted().length());
            dirtyFrom = d[0];
            dirtyTo = d[1];
        });
    }

    /**
     * Ricolora il testo di adesso con gli stili che dà {@code styler}: una
     * funzione pura, che può girare fuori dal thread JavaFX.
     */
    void refresh(Function<String, StyleSpans<Collection<String>>> styler) {
        long gen = ++requested;
        long v = version;
        String text = code.getText();
        if (text.length() <= SYNC_LIMIT || background == null) {
            StyleSpans<Collection<String>> spans = styler.apply(text);
            apply(gen, v, spans, StylePatch.changed(applied, spans, dirtyFrom, dirtyTo));
            return;
        }
        // Anche il confronto può attraversare tutti gli stili. La richiesta
        // invalida i pezzi precedenti e una modifica invalida questa risposta.
        StyleSpans<Collection<String>> previous = applied;
        int from = dirtyFrom;
        int to = dirtyTo;
        try {
            background.execute(() -> {
                StyleSpans<Collection<String>> spans = styler.apply(text);
                StylePatch.Range range = StylePatch.changed(previous, spans, from, to);
                Platform.runLater(() -> apply(gen, v, spans, range));
            });
        } catch (RejectedExecutionException e) {
            // L'applicazione si sta chiudendo: niente colori.
        }
    }

    /** Vero se non c'è nulla in calcolo o da applicare: serve alle prove. */
    boolean idle() {
        return dirtyFrom < 0 && applied != null && applied.length() == code.getLength();
    }

    private void apply(long gen, long v, StyleSpans<Collection<String>> spans, StylePatch.Range range) {
        if (gen != requested || v != version) {
            return;
        }
        applied = spans;
        dirtyFrom = range.start();
        dirtyTo = range.end();
        applyChunks(gen, v, spans);
    }

    private void applyChunks(long gen, long v, StyleSpans<Collection<String>> spans) {
        if (gen != requested || v != version) {
            // Il resto è già nel tratto da ricolorare: lo prende la prossima richiesta.
            return;
        }
        long deadline = System.nanoTime() + BUDGET_NANOS;
        while (dirtyFrom < dirtyTo) {
            int end = Math.min(dirtyTo, dirtyFrom + CHUNK);
            code.setStyleSpans(dirtyFrom, spans.subView(dirtyFrom, end));
            dirtyFrom = end;
            if (dirtyFrom < dirtyTo && System.nanoTime() > deadline) {
                Platform.runLater(() -> applyChunks(gen, v, spans));
                return;
            }
        }
        dirtyFrom = -1;
        dirtyTo = -1;
        afterApply.run();
    }
}
