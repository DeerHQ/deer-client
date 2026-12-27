package deer.client.app.grid;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * Annulla e ripeti a più livelli delle modifiche non salvate della griglia.
 * Ogni passo è lo stato delle modifiche prima di un'azione dell'utente (una
 * cella, un inserimento, un'eliminazione, una modifica in blocco):
 * {@link #undo} restituisce lo stato a cui tornare e tiene quello attuale per
 * {@link #redo}. Un'azione nuova svuota i passi da ripetere.
 *
 * @param <S> lo stato delle modifiche, immutabile
 */
public final class EditHistory<S> {
    /** Passi tenuti al massimo: i più vecchi si dimenticano. */
    public static final int MAX_STEPS = 200;

    private final Deque<S> undo = new ArrayDeque<>();
    private final Deque<S> redo = new ArrayDeque<>();
    private final int max;

    public EditHistory() {
        this(MAX_STEPS);
    }

    /** Una cronologia con al massimo {@code max} passi. */
    public EditHistory(int max) {
        this.max = Math.max(1, max);
    }

    /** Ricorda lo stato prima di un'azione. */
    public void record(S before) {
        undo.push(before);
        while (undo.size() > max) {
            undo.removeLast();
        }
        redo.clear();
    }

    /** Lo stato a cui tornare, se c'è; {@code current} resta per «Ripeti». */
    public Optional<S> undo(S current) {
        if (undo.isEmpty()) {
            return Optional.empty();
        }
        redo.push(current);
        return Optional.of(undo.pop());
    }

    /** Lo stato da rifare, se c'è; {@code current} resta per «Annulla». */
    public Optional<S> redo(S current) {
        if (redo.isEmpty()) {
            return Optional.empty();
        }
        undo.push(current);
        return Optional.of(redo.pop());
    }

    /** Toglie l'ultimo passo registrato: per un'azione che alla fine non ha cambiato niente. */
    public void dropLast() {
        undo.poll();
    }

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    public boolean canRedo() {
        return !redo.isEmpty();
    }

    /** Quanti passi si possono annullare. */
    public int undoSize() {
        return undo.size();
    }

    /** Dimentica tutto: dopo un salvataggio, un ripristino o una rilettura. */
    public void clear() {
        undo.clear();
        redo.clear();
    }
}
