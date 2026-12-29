package deer.client.app.editor;

import deer.client.app.sqleditor.MultiEdit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import org.fxmisc.undo.UndoManager;

/**
 * Gli a capo da rimettere annullando e ripetendo un incolla. Si tengono legati al passo della
 * cronologia, non al testo: due momenti diversi possono avere lo stesso testo nell'editor e a capo diversi.
 *
 * <p>Gli a capo cambiano solo con un incolla, e ogni incolla che li cambia è un passo: ogni punto della
 * cronologia ha quindi i suoi. Di un passo si tiene la sola differenza fra prima e dopo, perché ci si arriva
 * sempre da uno dei due lati: così non serve un limite oltre il quale tirare a indovinare.
 */
final class EndingsHistory {
    /**
     * @param step il passo, riconosciuto per identità
     * @param typed da com'erano gli a capo al testo di subito prima dell'incolla; {@code null} se erano tutti
     *     {@code \n}
     * @param pasted dal testo di prima a quello di dopo
     * @param kept gli a capo rimasti di prima dell'incolla, {@code null} con {@code typed}
     * @param plain vero se dopo sono tutti {@code \n}
     */
    private record Paste(Object step, LineEndings.Delta typed, LineEndings.Delta pasted,
            LineEndings.Kept kept, boolean plain) {}

    private final Deque<Paste> undo = new ArrayDeque<>();
    /** In fondo possono restare, fino al prossimo incolla, passi di un ramo tagliato: non tornano più. */
    private final Deque<Paste> redo = new ArrayDeque<>();

    /**
     * Fa un incolla e ne lega gli a capo al suo passo.
     *
     * @param mark aggiunge un passo che non cambia il testo, per un incolla che cambia solo gli a capo
     * @param current gli a capo di adesso; {@code null} se sono tutti {@code \n}
     * @param text il testo dell'editor
     * @param changes ciò che l'incolla cambia, dalla fine all'inizio
     * @param edit fa l'incolla; riceve il testo che ne esce, con i suoi a capo, e dà ciò che l'editor vi ha
     *     cambiato in più nello stesso passo
     * @return gli a capo di dopo
     */
    LineEndings paste(UndoManager<?> history, Runnable mark, LineEndings current, Supplier<String> text,
            List<MultiEdit.Change> changes, Function<String, List<MultiEdit.Change>> edit) {
        String before = text.get();
        String written = current == null ? before : current.restore(before);
        String after = LineEndings.replace(written, changes);
        // Un passo da annullare a sé: unito a una modifica vicina non si riconoscerebbe più.
        history.preventMerge();
        Object previous = history.getNextUndo();
        after = LineEndings.replace(after, edit.apply(after));
        history.preventMerge();
        if (after.equals(written)) {
            return current;
        }
        if (history.getNextUndo() == previous) {
            // Lo stesso testo con altri a capo: senza un passo suo il ramo di «Ripeti» resterebbe, con a capo
            // che non valgono più.
            mark.run();
        }
        LineEndings now = LineEndings.pasted(current, LineEndings.replace(written, changes.stream()
                .map(c -> new MultiEdit.Change(c.start(), c.end(), "")).toList()), after);
        LineEndings base = current == null ? LineEndings.plain(before) : current.over(written);
        redo.clear();
        undo.push(new Paste(history.getNextUndo(), current == null ? null : LineEndings.Delta.between(current, base),
                LineEndings.Delta.between(base, now == null ? LineEndings.plain(after) : now),
                current == null ? null : current.kept(), now == null));
        return now;
    }

    /**
     * Annulla o ripete un passo.
     *
     * @param again vero per «Ripeti»
     * @param endings gli a capo di adesso, letti prima e dopo il passo, che li può spostare; {@code null} se
     *     sono tutti {@code \n}
     * @param text il testo dell'editor
     * @param step esegue il passo
     * @return gli a capo di dopo
     */
    LineEndings step(UndoManager<?> history, boolean again, Supplier<LineEndings> endings,
            Supplier<String> text, Runnable step) {
        LineEndings current = endings.get();
        // La cronologia finta di un testo che sta ancora entrando non sa dire il prossimo passo.
        if (again ? history.isRedoAvailable() : history.isUndoAvailable()) {
            Object moved = again ? history.getNextRedo() : history.getNextUndo();
            Deque<Paste> from = again ? redo : undo;
            Paste paste = from.peek();
            if (paste != null && paste.step() == moved) {
                // Prima del passo: se da questo lato erano tutti «\n», le righe si leggono dal testo di adesso.
                LineEndings here = current == null ? LineEndings.plain(text.get()) : current;
                LineEndings then = again ? redone(paste, here) : undone(paste, here);
                (again ? undo : redo).push(from.pop());
                step.run();
                return then;
            }
        }
        step.run();
        return endings.get();
    }

    private static LineEndings undone(Paste paste, LineEndings here) {
        return paste.typed() == null ? null : paste.typed().back(paste.pasted().back(here)).with(paste.kept());
    }

    private static LineEndings redone(Paste paste, LineEndings here) {
        return paste.plain() ? null
                : paste.pasted().forward(paste.typed() == null ? here : paste.typed().forward(here));
    }
}
