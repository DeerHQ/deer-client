package deer.client.app.editor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.fxmisc.richtext.model.PlainTextChange;
import org.fxmisc.richtext.model.TextChange;
import org.fxmisc.undo.UndoManager;
import org.fxmisc.undo.UndoManagerFactory;
import org.reactfx.EventSource;

/**
 * La cronologia di Annulla dell'editor, con la possibilità di unire in un passo solo modifiche che
 * arrivano in momenti diversi: ciò che si scrive in un segnaposto e le sue ripetizioni, fatte al giro
 * dopo. Annullare solo una delle due lascerebbe valori diversi, mai scritti da nessuno.
 */
final class GroupedUndo {
    private final EventSource<List<PlainTextChange>> steps = new EventSource<>();
    private final Consumer<List<PlainTextChange>> apply;
    private final Duration pause;
    private UndoManager<List<PlainTextChange>> manager;
    /** Le modifiche del passo che si sta componendo; {@code null} se non se ne compone nessuno. */
    private List<PlainTextChange> held;
    /** Vero mentre si aggiunge un passo che non cambia il testo, che altrimenti la cronologia scarta. */
    private boolean marking;

    /**
     * @param apply come si applicano al testo le modifiche di un annulla o di un ripeti
     * @param pause dopo quanto tempo due modifiche non si uniscono più; {@code null} senza limite
     */
    GroupedUndo(Consumer<List<PlainTextChange>> apply, Duration pause) {
        this.apply = changes -> apply(apply, changes);
        this.pause = pause;
    }

    /** Una cronologia vuota; quella di prima smette di ascoltare quando l'editor la chiude. */
    UndoManager<List<PlainTextChange>> manager() {
        UndoManagerFactory factory = UndoManagerFactory.unlimitedHistoryFactory();
        held = null;
        manager = pause == null
                ? factory.createMultiChangeUM(steps, TextChange::invert, apply, PlainTextChange::mergeWith,
                        this::ignored)
                : factory.createMultiChangeUM(steps, TextChange::invert, apply, PlainTextChange::mergeWith,
                        this::ignored, pause);
        return manager;
    }

    private boolean ignored(PlainTextChange change) {
        return !marking && change.isIdentity();
    }

    /** Un passo di {@link #mark} non tocca l'area, che non ne direbbe nulla: la cronologia aspetta la conferma. */
    private void apply(Consumer<List<PlainTextChange>> area, List<PlainTextChange> changes) {
        if (changes.stream().allMatch(TextChange::isIdentity)) {
            steps.push(changes);
        } else {
            area.accept(changes);
        }
    }

    /** Aggiunge un passo che non cambia il testo; come ogni modifica, toglie quelli da ripetere. */
    void mark() {
        release();
        manager.preventMerge();
        marking = true;
        try {
            steps.push(List.of(new PlainTextChange(0, "", "")));
        } finally {
            marking = false;
        }
        manager.preventMerge();
    }

    /** Da qui le modifiche si tengono da parte, fino a {@link #release}. */
    void hold() {
        if (held == null) {
            held = new ArrayList<>();
        }
    }

    /** Una modifica del testo, compresa quella di un annulla o di un ripeti. */
    void record(List<PlainTextChange> changes) {
        if (held != null) {
            held.addAll(changes);
        } else {
            steps.push(changes);
        }
    }

    /** Chiude il passo in composizione, se c'è. */
    void release() {
        if (held == null) {
            return;
        }
        List<PlainTextChange> step = held;
        held = null;
        // La libreria unisce due passi a più modifiche una per una, senza tenere conto che qui ognuna
        // sposta le successive: un passo composto resta da solo.
        boolean composed = step.size() > 1;
        if (composed) {
            manager.preventMerge();
        }
        steps.push(step);
        if (composed) {
            manager.preventMerge();
        }
    }
}
