package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Annulla e ripeti del progettista: il modello non cambia mai, quindi ogni
 * passo è la versione precedente intera. Le pile hanno un limite, perché un
 * modello grande non riempia la memoria.
 */
final class ModelHistory {
    static final int LIMIT = 200;
    private final Deque<DataModel> undo = new ArrayDeque<>();
    private final Deque<DataModel> redo = new ArrayDeque<>();

    /** Ricorda il modello prima di una modifica; la pila del ripeti si svuota. */
    void record(DataModel before) {
        undo.push(before);
        while (undo.size() > LIMIT) {
            undo.removeLast();
        }
        redo.clear();
    }

    boolean canUndo() {
        return !undo.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    /** Il modello di prima; {@code current} va nel ripeti. */
    DataModel undo(DataModel current) {
        redo.push(current);
        return undo.pop();
    }

    /** Il modello annullato per ultimo; {@code current} torna nell'annulla. */
    DataModel redo(DataModel current) {
        undo.push(current);
        return redo.pop();
    }

    /** Dimentica tutto, per un modello nuovo o aperto da file. */
    void clear() {
        undo.clear();
        redo.clear();
    }
}
