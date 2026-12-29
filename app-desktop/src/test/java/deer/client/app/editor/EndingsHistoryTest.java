package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.sqleditor.MultiEdit;
import deer.client.sqltools.snippet.SnippetSession;
import deer.client.sqltools.snippet.SnippetText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.fxmisc.richtext.model.PlainTextChange;
import org.fxmisc.richtext.util.UndoUtils;
import org.fxmisc.undo.UndoManager;
import org.junit.jupiter.api.Test;

/** Annulla e Ripeti degli incolla, con la cronologia vera e il testo come lo tiene l'area. */
class EndingsHistoryTest {
    private final StringBuilder text = new StringBuilder();
    private final GroupedUndo grouped = new GroupedUndo(this::apply, null);
    private final UndoManager<List<PlainTextChange>> undo = grouped.manager();
    private final EndingsHistory history = new EndingsHistory();
    private LineEndings endings;

    private static String editor(String written) {
        return written.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String update(int n, String end) {
        return "UPDATE cassa SET n=" + n + " WHERE codice='A" + end + "B';";
    }

    private void open(String file) {
        text.append(editor(file));
        endings = LineEndings.of(file);
    }

    private void apply(List<PlainTextChange> changes) {
        for (PlainTextChange c : changes) {
            text.replace(c.getPosition(), c.getRemovalEnd(), c.getInserted());
        }
        if (endings != null) {
            endings = endings.changed(changes, at -> (int) text.chars().limit(at).filter(c -> c == '\n').count());
        }
        grouped.record(changes);
    }

    private void change(int start, int end, String inserted) {
        apply(List.of(new PlainTextChange(start, text.substring(start, end), inserted)));
    }

    private String written() {
        return endings == null ? text.toString() : endings.restore(text.toString());
    }

    private void paste(int start, int end, String clip) {
        if (endings == null && clip.indexOf('\r') < 0) {
            // Come SqlEditorTab: niente da ricordare.
            change(start, end, clip);
            return;
        }
        endings = history.paste(undo, grouped::mark, endings, text::toString,
                List.of(new MultiEdit.Change(start, end, clip)), after -> {
                    change(start, end, editor(clip));
                    return List.of();
                });
    }

    /** Ctrl+A e Ctrl+V. */
    private void pasteAll(String clip) {
        paste(0, text.length(), clip);
    }

    private void type(int at, String s) {
        change(at, at, s);
        undo.preventMerge();
    }

    private void undo() {
        endings = history.step(undo, false, () -> endings, text::toString, undo::undo);
    }

    private void redo() {
        endings = history.step(undo, true, () -> endings, text::toString, undo::redo);
    }

    @Test
    void dueAnnullaTornanoAlPrimoStatoAncheSeHaLoStessoTestoDelTerzo() {
        open(update(13, "\r\n"));
        pasteAll(update(27, "\n"));
        pasteAll(update(13, "\r"));
        undo();
        assertEquals(update(27, "\n"), written());
        undo();
        assertEquals(update(13, "\r\n"), written());
        redo();
        assertEquals(update(27, "\n"), written());
        redo();
        assertEquals(update(13, "\r"), written());
        undo();
        redo();
        assertEquals(update(13, "\r"), written());
        undo();
        undo();
        assertEquals(update(13, "\r\n"), written());
    }

    @Test
    void unaModificaDopoAnnullaTagliaIlRamoDiRipeti() {
        open(update(13, "\r\n"));
        pasteAll(update(27, "\r"));
        undo();
        type(text.length(), " ");
        pasteAll(update(27, "\n"));
        undo();
        assertEquals(update(13, "\r\n") + " ", written());
        undo();
        assertEquals(update(13, "\r\n"), written());
        redo();
        redo();
        assertEquals(update(27, "\n"), written());
    }

    /** Il testo dell'area non cambia, ma lo stato sì: è un passo come gli altri. */
    @Test
    void incollareSoloAltriACapoEUnPasso() {
        open(update(13, "\r\n"));
        pasteAll(update(27, "\r"));
        pasteAll(update(27, "\r\n"));
        undo();
        assertEquals(update(27, "\r"), written());
        undo();
        assertEquals(update(13, "\r\n"), written());
        redo();
        redo();
        assertEquals(update(27, "\r\n"), written());
        // Incollare di nuovo lo stesso non cambia nulla.
        Object last = undo.getNextUndo();
        pasteAll(update(27, "\r\n"));
        assertEquals(last, undo.getNextUndo());
        undo();
        assertEquals(update(27, "\r"), written());
    }

    /** In un segnaposto ripetuto il valore è uno solo, anche se nell'area il testo non cambia. */
    @Test
    void incollareSoloAltriACapoValeAncheNelleRipetizioni() {
        String sql = "UPDATE t SET a='%1$s' WHERE k='%1$s'";
        SnippetText.Expansion expansion = SnippetText.expand("UPDATE t SET a='${1:A\nB}' WHERE k='${1}'", Map.of());
        text.append(expansion.text());
        SnippetSession snippet = new SnippetSession(expansion, 0);
        int[] at = snippet.move(true);
        List<String> values = List.of("A\nB", "A\r\nB", "A\rB", "A\nB");
        for (String clip : values.subList(1, values.size())) {
            endings = history.paste(undo, grouped::mark, endings, text::toString,
                    List.of(new MultiEdit.Change(at[0], at[1], clip)),
                    after -> snippet.repeats(LineEndings.part(after, at[0], at[1])).stream()
                            .map(e -> new MultiEdit.Change(e.start(), e.end(), e.text())).toList());
            assertEquals(sql.formatted(clip), written());
        }
        for (String value : values.reversed().subList(1, values.size())) {
            undo();
            assertEquals(sql.formatted(value), written());
        }
        for (String value : values.subList(1, values.size())) {
            redo();
            assertEquals(sql.formatted(value), written());
        }
    }

    /** Con una scrittura fra il punto dell'incolla e il passo da ripetere, quello dopo teneva a capo vecchi. */
    @Test
    void incollareSoloAltriACapoTagliaIlRamoDiRipeti() {
        open(update(13, "\r\n"));
        type(text.length(), " ");
        pasteAll(update(27, "\n"));
        undo();
        undo();
        pasteAll(update(13, "\r"));
        assertFalse(undo.isRedoAvailable());
        redo();
        assertEquals(update(13, "\r"), written());
        undo();
        assertEquals(update(13, "\r\n"), written());
    }

    /** Un incolla di soli «\n» in un testo di soli «\n» non si ricorda: Ripeti non deve dargli altri a capo. */
    @Test
    void ripetiNonDaAltriACapoAUnIncollaSemplice() {
        open(update(13, "\n"));
        pasteAll(update(27, "\n"));
        undo();
        pasteAll(update(13, "\r\n"));
        redo();
        assertEquals(update(13, "\r\n"), written());
        undo();
        assertEquals(update(13, "\n"), written());
        assertNull(endings);
    }

    /** Le righe tolte a mano prima di molti incolla tornano con i loro a capo, non con quello più usato. */
    @Test
    void dopoMoltiIncollaTornanoAncheLeRigheTolteAMano() {
        String file = "-- nota\r\n-- nota\r\n" + update(13, "\r");
        open(file);
        type(0, "\n");
        change(0, text.length(), "x");
        undo.preventMerge();
        for (int n = 0; n < 50; n++) {
            pasteAll(update(n, n % 2 == 0 ? "\r" : "\r\n"));
        }
        for (int n = 49; n >= 0; n--) {
            assertEquals(update(n, n % 2 == 0 ? "\r" : "\r\n"), written());
            undo();
        }
        assertEquals("x", written());
        undo();
        assertEquals("\r\n" + file, written());
        undo();
        assertEquals(file, written());
    }

    /** Incolla, scritture, Annulla e Ripeti a caso: ogni punto della cronologia ridà sempre lo stesso testo. */
    @Test
    void ogniPuntoDellaCronologiaHaSempreGliStessiACapo() {
        String[] clips = {"a\r\nb", "a\nb", "a\rb", "b", "a\r\n\r\nb\r", "\n"};
        Random random = new Random(1011);
        open("a\r\nb\rc\nd");
        List<String> points = new ArrayList<>(List.of(written()));
        int at = 0;
        for (int i = 0; i < 4000; i++) {
            int kind = random.nextInt(8);
            if (kind < 3 && at > 0) {
                undo();
                at--;
            } else if (kind < 5 && at < points.size() - 1) {
                redo();
                at++;
            } else {
                int start = random.nextInt(text.length() + 1);
                int end = start + random.nextInt(text.length() - start + 1);
                Object before = undo.getNextUndo();
                if (random.nextInt(3) == 0) {
                    type(start, "\n");
                } else {
                    String clip = clips[random.nextInt(clips.length)];
                    boolean all = random.nextBoolean();
                    paste(all ? 0 : start, all ? text.length() : end, clip);
                    undo.preventMerge();
                }
                if (undo.getNextUndo() != before) {
                    points.subList(at + 1, points.size()).clear();
                    points.add(written());
                    at++;
                }
            }
            assertEquals(points.get(at), written(), "giro " + i + ", punto " + at);
        }
    }

    /** Dal contenuto le due righe «A» sono la stessa: conta quale si è tolta. */
    @Test
    void toltaUnaDiDueRigheUgualiLAltraTieneIlSuoACapo() {
        String file = "SELECT hex('X\nA\r\nA\nZ');";
        open(file);
        int first = text.indexOf("A\n");
        change(first, first + 2, "");
        undo.preventMerge();
        assertEquals("SELECT hex('X\nA\nZ');", written());
        undo();
        assertEquals(file, written());
        redo();
        assertEquals("SELECT hex('X\nA\nZ');", written());
        undo();
        change(first + 2, first + 4, "");
        undo.preventMerge();
        assertEquals("SELECT hex('X\nA\r\nZ');", written());
        // Un incolla annullato ridà lo stesso stato.
        paste(0, 0, "-- a\r\n");
        assertEquals("-- a\r\nSELECT hex('X\nA\r\nZ');", written());
        undo();
        assertEquals("SELECT hex('X\nA\r\nZ');", written());
    }

    /** Più modifiche in un passo, dalla fine all'inizio come con più cursori e poi al contrario annullando. */
    @Test
    void conPiuCursoriLeRigheRimasteTengonoILoroACapo() {
        String file = "A\rA\r\nA\nA\rA\r\nB";
        open(file);
        apply(List.of(new PlainTextChange(6, "A\n", ""), new PlainTextChange(2, "A\n", "C\nA\n"),
                new PlainTextChange(0, "A\n", "")));
        undo.preventMerge();
        assertEquals("CAA".length() + 2, text.chars().filter(c -> c != '\n').count());
        String after = written();
        assertTrue(after.endsWith("A\nA\r\nB"), after.replace("\r", "\\r").replace("\n", "\\n"));
        undo();
        assertEquals(file, written());
        redo();
        assertEquals(after, written());
    }

    /** Mentre un testo lungo entra nell'editor la cronologia è finta, e non sa dire il prossimo passo. */
    @Test
    void conLaCronologiaFintaNonSuccedeNulla() {
        UndoManager<?> none = UndoUtils.noOpUndoManager();
        assertNull(history.step(none, false, () -> null, text::toString, none::undo));
        assertNull(history.step(none, true, () -> null, text::toString, none::redo));
    }
}
