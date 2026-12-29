package deer.client.app.widgets;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.PlainTextChange;
import org.reactfx.Subscription;

/**
 * Rimette i cursori insieme al testo con Annulla e Ripeti. La cronologia dell'editor ricorda solo
 * il testo e lascia il cursore in fondo all'ultima modifica: chi fa una modifica con altri cursori
 * dice qui dov'erano prima e dove sono dopo.
 */
public final class UndoCarets {
    /** Oltre, i passi più vecchi tornano a rimettere solo il testo. */
    private static final int KEPT = 200;

    private record Step(List<PlainTextChange> done, List<PlainTextChange> undone, Runnable before, Runnable after) {}

    private final CodeArea area;
    private final Deque<Step> steps = new ArrayDeque<>();

    /**
     * @param area l'editor
     */
    public UndoCarets(CodeArea area) {
        this.area = area;
        area.multiPlainChanges().subscribe(this::changed);
    }

    /**
     * Fa una modifica come un passo a sé della cronologia.
     *
     * @param edit la modifica del testo, in un colpo solo
     * @param before rimette i cursori di prima, dopo un Annulla
     * @param after rimette i cursori di dopo, dopo un Ripeti
     */
    public void edit(Runnable edit, Runnable before, Runnable after) {
        List<PlainTextChange> done = new ArrayList<>();
        Subscription listening = area.multiPlainChanges().subscribe(done::addAll);
        // Unito a ciò che si è scritto appena prima o dopo, il passo non sarebbe più questo.
        area.getUndoManager().preventMerge();
        try {
            edit.run();
        } finally {
            listening.unsubscribe();
            area.getUndoManager().preventMerge();
        }
        if (done.isEmpty()) {
            return;
        }
        steps.addLast(new Step(done, done.reversed().stream().map(PlainTextChange::invert).toList(), before, after));
        if (steps.size() > KEPT) {
            steps.removeFirst();
        }
    }

    private void changed(List<PlainTextChange> changes) {
        if (!area.getUndoManager().isPerformingAction()) {
            return;
        }
        for (Iterator<Step> last = steps.descendingIterator(); last.hasNext();) {
            Step step = last.next();
            if (step.undone().equals(changes)) {
                afterAction(step.before());
                return;
            }
            if (step.done().equals(changes)) {
                afterAction(step.after());
                return;
            }
        }
    }

    /** L'editor mette il suo cursore dopo aver detto della modifica: qui si aspetta che abbia finito. */
    private void afterAction(Runnable carets) {
        ObservableBooleanValue performing = area.getUndoManager().performingActionProperty();
        performing.addListener(new ChangeListener<>() {
            @Override
            public void changed(ObservableValue<? extends Boolean> value, Boolean was, Boolean is) {
                if (!is) {
                    performing.removeListener(this);
                    carets.run();
                }
            }
        });
    }
}
