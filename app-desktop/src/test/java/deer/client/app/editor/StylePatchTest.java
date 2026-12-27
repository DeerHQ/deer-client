package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;
import org.fxmisc.richtext.model.StyleSpan;
import org.fxmisc.richtext.model.StyleSpans;
import org.junit.jupiter.api.Test;

class StylePatchTest {
    private static final String[] PIECES = {"SELECT ", "a", " FROM t", " WHERE x = 'testo'", "-- nota\n", "/* blocco ",
        "*/", "'", "\"Id\"", " 42", ";\n", "$$ corpo $$", "$$", "\n", "(", ")", " :p", "e'x'", "/", "\n/\n"};

    /** Lo stile di ogni carattere. */
    private static List<Collection<String>> chars(StyleSpans<Collection<String>> spans) {
        List<Collection<String>> out = new ArrayList<>();
        for (StyleSpan<Collection<String>> s : spans) {
            for (int k = 0; k < s.getLength(); k++) {
                out.add(s.getStyle());
            }
        }
        return out;
    }

    private static String random(Random r, int pieces) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < pieces; k++) {
            sb.append(PIECES[r.nextInt(PIECES.length)]);
        }
        return sb.toString();
    }

    /**
     * Prova d'oro: dopo modifiche casuali, il documento con gli stili vecchi
     * (e uno stile qualunque sul testo inserito) più il solo tratto
     * ricolorato è identico al testo colorato da capo.
     */
    @Test
    void il_tratto_ricolorato_rende_gli_stessi_colori_di_una_colorazione_completa() {
        for (SqlFlavor flavor : new SqlFlavor[] {SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.MYSQL}) {
            Random r = new Random(117);
            for (int round = 0; round < 1500; round++) {
                String text = random(r, 1 + r.nextInt(40));
                StyleSpans<Collection<String>> applied = SqlHighlighter.highlight(text, flavor);
                List<Collection<String>> doc = chars(applied);
                int from = -1;
                int to = -1;
                int edits = 1 + r.nextInt(3);
                for (int e = 0; e < edits; e++) {
                    int pos = r.nextInt(text.length() + 1);
                    int removed = r.nextInt(Math.min(8, text.length() - pos) + 1);
                    String inserted = r.nextInt(3) == 0 ? "" : random(r, 1 + r.nextInt(2));
                    if (removed == 0 && inserted.isEmpty()) {
                        inserted = "x";
                    }
                    text = text.substring(0, pos) + inserted + text.substring(pos + removed);
                    for (int k = 0; k < removed; k++) {
                        doc.remove(pos);
                    }
                    for (int k = 0; k < inserted.length(); k++) {
                        doc.add(pos, List.of("qualunque"));
                    }
                    int[] d = StylePatch.dirtyAfter(from, to, pos, removed, inserted.length());
                    from = d[0];
                    to = d[1];
                }
                StyleSpans<Collection<String>> now = SqlHighlighter.highlight(text, flavor);
                StylePatch.Range range = StylePatch.changed(applied, now, from, to);
                List<Collection<String>> expected = chars(now);
                List<Collection<String>> patched = new ArrayList<>(doc);
                for (int k = range.start(); k < range.end(); k++) {
                    patched.set(k, expected.get(k));
                }
                assertEquals(expected, patched, flavor + " giro " + round + " testo «" + text + "» tratto " + range);
            }
        }
    }

    @Test
    void scrivere_un_carattere_in_mezzo_a_uno_script_lungo_ricolora_poco() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 2000; k++) {
            sb.append("SELECT a, b FROM t WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        StyleSpans<Collection<String>> applied = SqlHighlighter.highlight(text, SqlFlavor.POSTGRESQL);
        int pos = text.length() / 2;
        pos = text.indexOf("FROM", pos) + 4;
        String edited = text.substring(0, pos) + " x" + text.substring(pos);
        StylePatch.Range range = StylePatch.changed(applied, SqlHighlighter.highlight(edited, SqlFlavor.POSTGRESQL),
                pos, pos + 2);
        assertTrue(range.end() - range.start() <= 10, "tratto " + range);
        assertTrue(range.start() <= pos && range.end() >= pos + 2);
    }

    @Test
    void aprire_un_commento_ricolora_fino_in_fondo() {
        String text = "SELECT 1;\nSELECT 2;\nSELECT 3;\n";
        StyleSpans<Collection<String>> applied = SqlHighlighter.highlight(text, SqlFlavor.POSTGRESQL);
        String edited = "/*" + text;
        StylePatch.Range range = StylePatch.changed(applied, SqlHighlighter.highlight(edited, SqlFlavor.POSTGRESQL),
                0, 2);
        assertEquals(new StylePatch.Range(0, edited.length()), range);
    }

    @Test
    void senza_stili_di_prima_si_ricolora_tutto_e_senza_cambi_niente() {
        StyleSpans<Collection<String>> s = SqlHighlighter.highlight("SELECT 1", SqlFlavor.POSTGRESQL);
        assertEquals(new StylePatch.Range(0, 8), StylePatch.changed(null, s, -1, -1));
        assertTrue(StylePatch.changed(s, s, -1, -1).isEmpty());
    }

    @Test
    void il_tratto_toccato_segue_le_modifiche() {
        // Inserire prima del tratto lo sposta; togliere dentro lo accorcia.
        assertEquals(List.of(2, 8), List.of(box(StylePatch.dirtyAfter(-1, -1, 2, 0, 6))));
        assertEquals(List.of(0, 11), List.of(box(StylePatch.dirtyAfter(2, 8, 0, 0, 3))));
        assertEquals(List.of(2, 5), List.of(box(StylePatch.dirtyAfter(2, 8, 4, 3, 0))));
        assertEquals(List.of(2, 20), List.of(box(StylePatch.dirtyAfter(2, 8, 18, 0, 2))));
    }

    private static Integer[] box(int[] a) {
        return new Integer[] {a[0], a[1]};
    }
}
