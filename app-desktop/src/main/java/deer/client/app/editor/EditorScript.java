package deer.client.app.editor;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import org.fxmisc.richtext.CodeArea;

/**
 * Le istruzioni del testo dell'editor, divise una volta per ogni versione del
 * testo e condivise da chi le usa: parentesi, righe sopra le istruzioni,
 * schema dello script, esecuzione e analisi. Dopo una modifica il
 * modello si aggiorna rileggendo solo le istruzioni attorno
 * ({@link ScriptModel#update(String)}).
 *
 * <p>Si usa dal thread JavaFX. {@link #model()} risponde subito, e serve a
 * ciò che l'utente chiede con un comando. {@link #request(Consumer)} serve a
 * ciò che parte da solo mentre si scrive: se il modello va letto da capo su
 * un testo lungo, la lettura gira in background.
 */
final class EditorScript {
    /** Fino a questa lunghezza, di testo intero o di testo inserito dall'ultimo modello, si divide subito. */
    static final int SYNC_LIMIT = EditorHighlighter.SYNC_LIMIT;

    private final CodeArea code;
    private final Supplier<SqlFlavor> flavor;
    private final Executor background;
    /** Cresce a ogni modifica del testo. */
    private long version;
    private ScriptModel model;
    private long modelVersion = -1;
    /** I caratteri inseriti dopo l'ultimo modello: quanto costerà al più aggiornarlo. */
    private long insertedSince;
    /**
     * Quanti caratteri all'inizio e alla fine del testo nessuna modifica ha toccato dopo l'ultimo
     * modello: aggiornarlo non confronta i due testi. La lunghezza si conta dalle modifiche; se
     * non torna con quella del testo, i due testi si confrontano come senza questi conti.
     */
    private int samePrefix = Integer.MAX_VALUE;
    private int sameSuffix = Integer.MAX_VALUE;
    private int length;
    /** Chi aspetta il modello che si sta leggendo in background, e per quale versione e dialetto. */
    private final List<Consumer<ScriptModel>> waiting = new ArrayList<>();
    private long waitingVersion = -1;
    private SqlFlavor waitingFlavor;
    /** Quante volte il modello è stato calcolato, e quante istruzioni ha riletto l'ultima: per le prove. */
    private int builds;

    EditorScript(CodeArea code, Supplier<SqlFlavor> flavor, Executor background) {
        this.code = code;
        this.flavor = flavor;
        this.background = background;
        this.length = code.getLength();
        code.plainTextChanges().subscribe(c -> {
            version++;
            insertedSince += c.getInserted().length();
            samePrefix = Math.min(samePrefix, c.getPosition());
            sameSuffix = Math.min(sameSuffix, length - c.getPosition() - c.getRemoved().length());
            length += c.getInserted().length() - c.getRemoved().length();
        });
    }

    /** @return vero se il modello del testo e del dialetto di adesso c'è già */
    boolean current() {
        return model != null && modelVersion == version && model.flavor().equals(flavor.get());
    }

    /**
     * Il modello del testo di adesso, subito. Oltre {@link SqlEditorTab#LARGE_TEXT}
     * caratteri non si tiene: nessuno lo chiede da solo, e peserebbe quanto il testo.
     *
     * @return il modello
     */
    ScriptModel model() {
        if (current()) {
            return model;
        }
        String text = code.getText();
        SqlFlavor f = flavor.get();
        if (text.length() > SqlEditorTab.LARGE_TEXT) {
            model = null;
            return ScriptModel.of(text, f);
        }
        store(next(model, text, f, samePrefix, sameSuffix, length), version);
        return model;
    }

    /**
     * Il modello di adesso, se c'è o se costa poco averlo subito: serve a ciò
     * che parte da solo e vuole una risposta. Altrimenti lo si prepara in
     * background per la prossima volta.
     *
     * @return il modello, o {@code null}: anche oltre {@link SqlEditorTab#LARGE_TEXT}
     */
    ScriptModel modelIfCheap() {
        if (current()) {
            return model;
        }
        if (code.getLength() > SqlEditorTab.LARGE_TEXT) {
            return null;
        }
        if (cheap()) {
            return model();
        }
        request(ready -> {});
        return null;
    }

    /** Vero se il testo è breve, o se basta rileggere attorno a ciò che è cambiato. */
    private boolean cheap() {
        return code.getLength() <= SYNC_LIMIT || (model != null && model.flavor().equals(flavor.get())
                && model.updatesIncrementally()
                && insertedSince <= SYNC_LIMIT);
    }

    /**
     * Dà il modello del testo di adesso a {@code then}, sul thread JavaFX:
     * subito se c'è o se costa poco, altrimenti dopo averlo letto in
     * background. Se nel frattempo il testo cambia, {@code then} non si
     * chiama: chi ha chiesto richiede alla prossima pausa della scrittura.
     *
     * @param then chi usa il modello
     */
    void request(Consumer<ScriptModel> then) {
        if (current()) {
            then.accept(model);
            return;
        }
        int length = code.getLength();
        SqlFlavor f = flavor.get();
        if (cheap() || background == null) {
            then.accept(model());
            return;
        }
        long v = version;
        if (waitingVersion == v && f.equals(waitingFlavor)) {
            waiting.add(then);
            return;
        }
        waiting.clear();
        waiting.add(then);
        waitingVersion = v;
        waitingFlavor = f;
        String text = code.getText();
        ScriptModel previous = model;
        int prefix = samePrefix;
        int suffix = sameSuffix;
        int counted = length;
        try {
            background.execute(() -> {
                ScriptModel next = next(previous, text, f, prefix, suffix, counted);
                Platform.runLater(() -> {
                    if (waitingVersion != v || !f.equals(waitingFlavor)) {
                        return;
                    }
                    waitingVersion = -1;
                    List<Consumer<ScriptModel>> all = List.copyOf(waiting);
                    waiting.clear();
                    if (version != v || !f.equals(flavor.get())) {
                        return;
                    }
                    if (text.length() <= SqlEditorTab.LARGE_TEXT) {
                        store(next, v);
                    }
                    all.forEach(c -> c.accept(next));
                });
            });
        } catch (RejectedExecutionException e) {
            // L'applicazione si sta chiudendo.
            waiting.clear();
            waitingVersion = -1;
        }
    }

    /** @return quante volte il modello è stato calcolato o aggiornato: serve alle prove */
    int builds() {
        return builds;
    }

    /** @return le istruzioni rilette dall'ultimo aggiornamento, -1 se il modello non c'è: serve alle prove */
    int lastReread() {
        return model == null ? -1 : model.reread();
    }

    /** Il modello del testo, da quello di prima: senza confrontare i testi se il conto delle modifiche torna. */
    private static ScriptModel next(ScriptModel previous, String text, SqlFlavor f, int prefix, int suffix,
            int counted) {
        if (counted != text.length() || prefix < 0 || suffix < 0) {
            return ScriptModel.next(previous, text, f);
        }
        return ScriptModel.next(previous, text, f, prefix, suffix);
    }

    private void store(ScriptModel next, long forVersion) {
        if (next != model) {
            builds++;
        }
        model = next;
        modelVersion = forVersion;
        insertedSince = 0;
        samePrefix = Integer.MAX_VALUE;
        sameSuffix = Integer.MAX_VALUE;
    }
}
