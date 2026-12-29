package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class VimEngineTest {
    /** Un testo in memoria con annulla e ripeti. */
    static final class Text implements VimEngine.Buffer {
        String text;
        int anchor;
        int caret;
        final Deque<String> undo = new ArrayDeque<>();
        final Deque<String> redo = new ArrayDeque<>();

        Text(String text, int caret) {
            this.text = text;
            this.caret = caret;
            this.anchor = caret;
        }

        @Override
        public String text() {
            return text;
        }

        @Override
        public int caret() {
            return caret;
        }

        @Override
        public void select(int anchor, int caret) {
            this.anchor = anchor;
            this.caret = caret;
        }

        @Override
        public void replace(int start, int end, String t) {
            undo.push(text);
            redo.clear();
            text = text.substring(0, start) + t + text.substring(end);
            caret = start + t.length();
            anchor = caret;
        }

        @Override
        public void undo() {
            if (!undo.isEmpty()) {
                redo.push(text);
                text = undo.pop();
                caret = Math.min(caret, text.length());
            }
        }

        @Override
        public void redo() {
            if (!redo.isEmpty()) {
                undo.push(text);
                text = redo.pop();
            }
        }
    }

    private final List<String> calls = new ArrayList<>();
    private final VimEngine vim = new VimEngine(new VimEngine.Actions() {
        @Override
        public void save() {
            calls.add("save");
        }

        @Override
        public void close() {
            calls.add("close");
        }

        @Override
        public void commandLine(char prompt) {
            calls.add("line" + prompt);
        }

        @Override
        public void message(String message) {
            calls.add(message);
        }
    });

    private void keys(Text t, String keys) {
        for (char c : keys.toCharArray()) {
            vim.key(String.valueOf(c), t);
        }
    }

    @Test
    void iMovimentiPortanoIlCursore() {
        Text t = new Text("SELECT nome, citta\nFROM clienti\nWHERE id = 1", 0);
        keys(t, "w");
        assertEquals(7, t.caret);
        keys(t, "e");
        assertEquals(10, t.caret);
        keys(t, "b");
        assertEquals(7, t.caret);
        keys(t, "$");
        assertEquals(17, t.caret);
        keys(t, "0");
        assertEquals(0, t.caret);
        keys(t, "j");
        assertEquals(19, t.caret);
        keys(t, "G");
        assertEquals(32, t.caret);
        keys(t, "gg");
        assertEquals(0, t.caret);
        keys(t, "2l");
        assertEquals(2, t.caret);
        keys(t, "h");
        assertEquals(1, t.caret);
        keys(t, "2G");
        assertEquals(19, t.caret);
    }

    @Test
    void ddCancellaLaRigaEPLaRimette() {
        Text t = new Text("a\nb\nc", 2);
        keys(t, "dd");
        assertEquals("a\nc", t.text);
        assertEquals("b\n", vim.register());
        keys(t, "p");
        assertEquals("a\nc\nb", t.text);
        keys(t, "u");
        assertEquals("a\nc", t.text);
        vim.key("<C-r>", t);
        assertEquals("a\nc\nb", t.text);
        keys(t, "ggP");
        assertEquals("b\na\nc\nb", t.text);
    }

    @Test
    void gliOperatoriConUnMovimento() {
        Text t = new Text("SELECT nome FROM t", 7);
        keys(t, "dw");
        assertEquals("SELECT FROM t", t.text);
        keys(t, "yw");
        assertEquals("FROM ", vim.register());
        keys(t, "cwWHERE");
        assertEquals(VimEngine.Mode.INSERT, vim.mode());
        // Nel modo inserimento i tasti arrivano all'editor: qui li scrive la prova.
        assertFalse(vim.key("W", t));
        vim.key("<Esc>", t);
        assertEquals(VimEngine.Mode.NORMAL, vim.mode());
        assertEquals("SELECT  t", t.text);
        Text u = new Text("uno due tre", 0);
        keys(u, "d$");
        assertEquals("", u.text);
        Text v = new Text("uno due tre", 4);
        keys(v, "x");
        assertEquals("uno ue tre", v.text);
        keys(v, "D");
        assertEquals("uno ", v.text);
    }

    @Test
    void yyEDjSonoPerRighe() {
        Text t = new Text("a\nb\nc\nd", 0);
        keys(t, "yy");
        assertEquals("a\n", vim.register());
        keys(t, "dj");
        assertEquals("c\nd", t.text);
        keys(t, "2dd");
        assertEquals("", t.text);
    }

    @Test
    void iModiDiInserimento() {
        Text t = new Text("abc\ndef", 1);
        keys(t, "A");
        assertEquals(3, t.caret);
        vim.key("<Esc>", t);
        assertEquals(2, t.caret, "Esc torna indietro di un carattere");
        keys(t, "o");
        assertEquals("abc\n\ndef", t.text);
        assertEquals(4, t.caret);
        vim.key("<Esc>", t);
        keys(t, "kI");
        assertEquals(0, t.caret);
    }

    @Test
    void ilModoVisualeSelezionaECancella() {
        Text t = new Text("SELECT nome FROM t", 7);
        keys(t, "v");
        assertEquals(VimEngine.Mode.VISUAL, vim.mode());
        keys(t, "e");
        assertEquals(7, t.anchor);
        assertEquals(11, t.caret);
        keys(t, "d");
        assertEquals("SELECT  FROM t", t.text);
        assertEquals("nome", vim.register());
        assertEquals(VimEngine.Mode.NORMAL, vim.mode());
    }

    @Test
    void laRicercaEIComandi() {
        Text t = new Text("select a; select b; select c", 0);
        keys(t, "/");
        assertEquals("line/", calls.getLast());
        vim.command('/', "select", t);
        assertEquals(10, t.caret);
        keys(t, "n");
        assertEquals(20, t.caret);
        keys(t, "n");
        assertEquals(0, t.caret, "ricomincia dall'inizio");
        keys(t, "N");
        assertEquals(20, t.caret);
        vim.command(':', "w", t);
        vim.command(':', "q", t);
        vim.command(':', "boh", t);
        assertTrue(calls.containsAll(List.of("save", "close", "E492: boh")));
    }

    @Test
    void iTagliNonSpezzanoUnEmoji() {
        for (String cut : List.of("x", "dl", "vd", "de", "D")) {
            Text t = new Text("'A🙂'", 0);
            keys(t, "2l" + cut);
            assertEquals(cut.equals("de") || cut.equals("D") ? "'A" : "'A'", t.text, cut);
        }
        Text t = new Text("'A🙂'", 0);
        keys(t, "3l");
        assertEquals(4, t.caret, "l salta l'emoji intera");
        keys(t, "h");
        assertEquals(2, t.caret);
        keys(t, "a");
        assertEquals(4, t.caret, "a scrive dopo l'emoji");
    }

    @Test
    void iMovimentiDiParolaERigaRestanoSuiConfini() {
        Text t = new Text("a 🙂🙂\nbbbb", 0);
        keys(t, "e");
        assertEquals(4, t.caret);
        keys(t, "$");
        assertEquals(4, t.caret);
        keys(t, "j");
        assertEquals(10, t.caret, "la colonna si conta in caratteri");
        keys(t, "k");
        assertEquals(4, t.caret);
        keys(t, "vhd");
        assertEquals("a \nbbbb", t.text);
    }

    @Test
    void unNumeroDiRigaEnormeVaAllUltima() {
        for (String line : List.of("2147483647", "2147483648", "4294967296", "999999999999")) {
            Text t = new Text("uno\ndue\ntre", 0);
            vim.command(':', line, t);
            assertEquals(8, t.caret, line);
        }
    }

    @Test
    void ilNumeroDavantiRipete() {
        Text t = new Text("a b c d e", 0);
        keys(t, "3w");
        assertEquals(6, t.caret);
        assertEquals("", vim.pending());
        keys(t, "2");
        assertEquals("2", vim.pending());
    }

    @Test
    void ilConteggioDellOperatoreSiMoltiplicaPerQuelloDelMovimento() {
        String text = "SELECT 'a b c d e f g h i j k l m n o p q r s t u v w x y z' AS parole;";
        Text t = new Text(text, 0);
        keys(t, "gg8l2d3w");
        assertEquals(text.replace("a b c d e f ", ""), t.text);

        keys(t, "2d3");
        assertEquals("2d3", vim.pending());
        vim.key("<Esc>", t);
        keys(t, "dw");
        assertEquals(text.replace("a b c d e f g ", ""), t.text);
    }
}
