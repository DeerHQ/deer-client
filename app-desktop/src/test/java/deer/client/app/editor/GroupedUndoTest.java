package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.fxmisc.richtext.model.PlainTextChange;
import org.fxmisc.undo.UndoManager;
import org.junit.jupiter.api.Test;

class GroupedUndoTest {
    private final StringBuilder text = new StringBuilder("'AB' 'AB'");
    private GroupedUndo history;

    private void apply(List<PlainTextChange> changes) {
        for (PlainTextChange c : changes) {
            text.replace(c.getPosition(), c.getRemovalEnd(), c.getInserted());
        }
        history.record(changes);
    }

    @Test
    void unPassoCompostoSiAnnullaESiRipeteIntero() {
        history = new GroupedUndo(this::apply, null);
        UndoManager<List<PlainTextChange>> undo = history.manager();
        history.hold();
        apply(List.of(new PlainTextChange(1, "AB", "MN19")));
        apply(List.of(new PlainTextChange(8, "AB", "MN19")));
        history.release();
        assertEquals("'MN19' 'MN19'", text.toString());
        undo.undo();
        assertEquals("'AB' 'AB'", text.toString());
        undo.redo();
        assertEquals("'MN19' 'MN19'", text.toString());
    }
}
