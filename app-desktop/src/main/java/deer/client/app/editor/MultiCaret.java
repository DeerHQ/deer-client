package deer.client.app.editor;

import deer.client.app.sqleditor.MultiEdit;
import deer.client.app.sqleditor.MultiEdit.Range;
import deer.client.app.widgets.UndoCarets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.IntConsumer;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import org.fxmisc.richtext.CaretNode;
import org.fxmisc.richtext.CharacterHit;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.MultiChangeBuilder;
import org.fxmisc.richtext.SelectionImpl;
import org.fxmisc.richtext.model.TwoDimensional;

/**
 * Più cursori nell'editor SQL, con i cursori e le selezioni in più di
 * RichTextFX. Alt+clic aggiunge un cursore, Alt+trascinamento fa una
 * selezione rettangolare (un cursore per riga), Shortcut+D seleziona la
 * prossima occorrenza della selezione. Scrivere, cancellare (Backspace, Canc),
 * Invio e incollare valgono per tutti i cursori, in un solo passo da annullare;
 * se si incollano tante righe quanti sono i cursori, ne va una a ciascuno. «Incolla»
 * arriva dall'editor, da tastiera o da menu che venga. Esc,
 * le frecce, un clic o una modifica fatta altrove tornano a un cursore solo.
 */
final class MultiCaret {
    private static final KeyCombination NEXT = KeyCombination.keyCombination("Shortcut+D");

    private final CodeArea code;
    private final IntConsumer onCount;
    /** Annulla e Ripeti rimettono anche i cursori. */
    private final UndoCarets undo;
    /** I cursori in più, oltre a quello principale dell'editor. */
    private final List<Range> extras = new ArrayList<>();
    private final List<CaretNode> caretNodes = new ArrayList<>();
    private final List<SelectionImpl<Collection<String>, String, Collection<String>>> selectionNodes =
            new ArrayList<>();
    private boolean applying;
    private int dragLine = -1;
    private int dragColumn;
    private boolean dragged;
    private int counter;
    private double charWidth;
    private double lineX;

    /**
     * @param code l'editor
     * @param onCount chiamato con il numero dei cursori quando cambia
     */
    MultiCaret(CodeArea code, IntConsumer onCount) {
        this.code = code;
        this.onCount = onCount;
        this.undo = new UndoCarets(code);
        code.addEventFilter(KeyEvent.KEY_PRESSED, this::keyPressed);
        code.addEventFilter(KeyEvent.KEY_TYPED, this::keyTyped);
        code.addEventFilter(MouseEvent.MOUSE_PRESSED, this::mousePressed);
        code.addEventFilter(MouseEvent.MOUSE_DRAGGED, this::mouseDragged);
        code.addEventFilter(MouseEvent.MOUSE_RELEASED, this::mouseReleased);
        code.plainTextChanges().subscribe(c -> {
            if (!applying && !extras.isEmpty()) {
                clear();
            }
        });
    }

    /** @return quanti cursori ci sono, compreso quello principale */
    int count() {
        return extras.size() + 1;
    }

    /** @return vero se ci sono cursori in più */
    boolean active() {
        return !extras.isEmpty();
    }

    /** @return tutti i cursori, con il principale per ultimo; quelli dentro la sua selezione sono lui */
    List<Range> ranges() {
        return MultiEdit.distinct(extras, new Range(code.getAnchor(), code.getCaretPosition()));
    }

    /**
     * Aggiunge un cursore in più.
     *
     * @param anchor l'inizio della selezione
     * @param caret il cursore
     */
    void add(int anchor, int caret) {
        int len = code.getLength();
        Range r = new Range(Math.clamp(anchor, 0, len), Math.clamp(caret, 0, len));
        Range main = new Range(code.getAnchor(), code.getCaretPosition());
        if (r.equals(main) || extras.contains(r)) {
            return;
        }
        extras.add(r);
        redraw();
    }

    /** Torna a un cursore solo. */
    void clear() {
        if (extras.isEmpty()) {
            return;
        }
        extras.clear();
        redraw();
    }

    /** Shortcut+D: la parola sotto il cursore, poi la prossima occorrenza della selezione. */
    void selectNext() {
        String selected = code.getSelectedText();
        String text = code.getText();
        if (selected.isEmpty()) {
            int caret = code.getCaretPosition();
            int s = caret;
            int e = caret;
            while (s > 0 && word(text.charAt(s - 1))) {
                s--;
            }
            while (e < text.length() && word(text.charAt(e))) {
                e++;
            }
            if (e > s) {
                code.selectRange(s, e);
            }
            return;
        }
        List<Range> all = ranges();
        int from = code.getSelection().getEnd();
        int at = MultiEdit.nextOccurrence(text, selected, from, all);
        if (at < 0) {
            return;
        }
        extras.add(new Range(code.getAnchor(), code.getCaretPosition()));
        code.selectRange(at, at + selected.length());
        code.requestFollowCaret();
        redraw();
    }

    private static boolean word(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    // --- Tastiera ------------------------------------------------------------------------------

    private void keyPressed(KeyEvent e) {
        if (NEXT.match(e)) {
            selectNext();
            e.consume();
            return;
        }
        if (extras.isEmpty()) {
            return;
        }
        KeyCode k = e.getCode();
        if (e.isShortcutDown() || e.isAltDown()) {
            // Anche con Ctrl le frecce muovono un cursore solo, e «Seleziona tutto» non ne lascia altri.
            if (k.isNavigationKey() || k == KeyCode.A && e.isShortcutDown()) {
                clear();
            }
            return;
        }
        switch (k) {
            case ESCAPE -> {
                clear();
                e.consume();
            }
            case BACK_SPACE -> {
                apply(MultiEdit.Op.BACKSPACE, List.of());
                e.consume();
            }
            case DELETE -> {
                apply(MultiEdit.Op.DELETE, List.of());
                e.consume();
            }
            case ENTER -> {
                apply(MultiEdit.Op.TYPE, List.of("\n"));
                e.consume();
            }
            case LEFT, RIGHT, UP, DOWN, HOME, END, PAGE_UP, PAGE_DOWN -> clear();
            default -> { }
        }
    }

    private void keyTyped(KeyEvent e) {
        if (extras.isEmpty() || e.isShortcutDown() || e.isControlDown()) {
            return;
        }
        String ch = e.getCharacter();
        if (ch.isEmpty() || ch.charAt(0) < 0x20 || ch.charAt(0) == 0x7f) {
            return;
        }
        apply(MultiEdit.Op.TYPE, List.of(ch));
        e.consume();
    }

    /** La stessa modifica a tutti i cursori, in un solo passo da annullare. */
    void apply(MultiEdit.Op op, List<String> inserts) {
        List<Range> all = ranges();
        MultiEdit.Result r = MultiEdit.apply(code.getText(), all, op, inserts);
        if (r.changes().isEmpty()) {
            return;
        }
        applying = true;
        try {
            undo.edit(() -> {
                MultiChangeBuilder<Collection<String>, String, Collection<String>> b = code.createMultiChange(
                        r.changes().size());
                for (MultiEdit.Change c : r.changes()) {
                    b.replaceText(c.start(), c.end(), c.text());
                }
                b.commit();
            }, () -> show(all), () -> show(r.ranges()));
            show(r.ranges());
        } finally {
            applying = false;
        }
    }

    /** Mette questi cursori, con il principale per ultimo. */
    private void show(List<Range> all) {
        extras.clear();
        extras.addAll(all.subList(0, all.size() - 1));
        Range main = all.getLast();
        code.selectRange(main.anchor(), main.caret());
        redraw();
    }

    // --- Mouse ---------------------------------------------------------------------------------

    private int[] lineColumn(MouseEvent e) {
        CharacterHit hit = code.hit(e.getX(), e.getY());
        int index = Math.min(hit.getInsertionIndex(), code.getLength());
        TwoDimensional.Position p = code.offsetToPosition(index, TwoDimensional.Bias.Forward);
        return new int[] {p.getMajor(), p.getMinor(), index};
    }

    private void mousePressed(MouseEvent e) {
        if (e.getButton() != MouseButton.PRIMARY) {
            return;
        }
        if (!e.isAltDown()) {
            clear();
            return;
        }
        int[] at = lineColumn(e);
        dragLine = at[0];
        dragColumn = at[1];
        dragged = false;
        measure(dragLine);
        code.requestFocus();
        e.consume();
    }

    private void mouseDragged(MouseEvent e) {
        if (dragLine < 0) {
            return;
        }
        int[] at = lineColumn(e);
        // La colonna dal punto x, anche oltre la fine delle righe corte.
        List<Range> rect = MultiEdit.rectangle(code.getText(), dragLine, dragColumn, at[0],
                Math.max(at[1], column(e)));
        if (rect.isEmpty()) {
            return;
        }
        dragged = true;
        extras.clear();
        Range main = rect.getLast();
        extras.addAll(rect.subList(0, rect.size() - 1));
        code.selectRange(main.anchor(), main.caret());
        redraw();
        e.consume();
    }

    /**
     * La colonna sotto il mouse anche oltre la fine di una riga corta,
     * misurata con la larghezza dei caratteri della riga dove è cominciato
     * il trascinamento (il carattere è a larghezza fissa).
     */
    private int column(MouseEvent e) {
        if (charWidth <= 0) {
            return 0;
        }
        return (int) Math.max(0, Math.round((e.getScreenX() - lineX) / charWidth));
    }

    private void measure(int line) {
        charWidth = 0;
        int start = code.getAbsolutePosition(line, 0);
        int length = code.getParagraph(line).length();
        if (length == 0) {
            return;
        }
        code.getCharacterBoundsOnScreen(start, start + 1).ifPresent(b -> {
            charWidth = b.getWidth();
            lineX = b.getMinX();
        });
    }

    private void mouseReleased(MouseEvent e) {
        if (dragLine < 0) {
            return;
        }
        if (!dragged) {
            int[] at = lineColumn(e);
            int index = at[2];
            if (code.getSelection().getLength() == 0 && extras.isEmpty() && code.getCaretPosition() == index) {
                // Alt+clic sul cursore stesso: niente da aggiungere.
            } else {
                add(index, index);
            }
        }
        dragLine = -1;
        e.consume();
    }

    // --- Disegno -------------------------------------------------------------------------------

    private void redraw() {
        for (CaretNode c : caretNodes) {
            code.removeCaret(c);
            c.dispose();
        }
        for (SelectionImpl<Collection<String>, String, Collection<String>> s : selectionNodes) {
            code.removeSelection(s);
            s.dispose();
        }
        caretNodes.clear();
        selectionNodes.clear();
        int len = code.getLength();
        for (Range r : extras) {
            String name = "multi-" + (counter++);
            if (!r.empty()) {
                SelectionImpl<Collection<String>, String, Collection<String>> s = new SelectionImpl<>(
                        name + "-sel", code, Math.min(r.start(), len), Math.min(r.end(), len));
                if (code.addSelection(s)) {
                    selectionNodes.add(s);
                }
            }
            CaretNode c = new CaretNode(name, code, Math.min(r.caret(), len));
            c.getStyleClass().add("sql-extra-caret");
            if (code.addCaret(c)) {
                caretNodes.add(c);
            }
        }
        onCount.accept(count());
    }
}
