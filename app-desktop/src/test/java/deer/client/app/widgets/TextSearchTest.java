package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.PatternSyntaxException;
import org.junit.jupiter.api.Test;

class TextSearchTest {
    private static final TextSearch.Options PLAIN = TextSearch.Options.DEFAULT;

    @Test
    void trovaTutteLeCorrispondenzeSenzaDistinguereMaiuscole() {
        List<TextSearch.Match> m = TextSearch.findAll("Select a FROM t; select b", "select", PLAIN);
        assertEquals(List.of(new TextSearch.Match(0, 6), new TextSearch.Match(17, 23)), m);
    }

    @Test
    void distingueMaiuscoleSeRichiesto() {
        var o = new TextSearch.Options(true, false, false);
        assertEquals(List.of(new TextSearch.Match(17, 23)), TextSearch.findAll("Select a FROM t; select b", "select", o));
    }

    @Test
    void ilTestoLetteraleNonEUnaRegex() {
        assertEquals(1, TextSearch.findAll("a.b axb", "a.b", PLAIN).size());
        assertEquals(2, TextSearch.findAll("a.b axb", "a.b", new TextSearch.Options(false, false, true)).size());
    }

    @Test
    void parolaInteraIgnoraLeParoleCheLaContengono() {
        var o = new TextSearch.Options(false, true, false);
        List<TextSearch.Match> m = TextSearch.findAll("id, user_id, idx, (id)", "id", o);
        assertEquals(List.of(new TextSearch.Match(0, 2), new TextSearch.Match(19, 21)), m);
    }

    @Test
    void parolaInteraFunzionaAncheConLeRegex() {
        var o = new TextSearch.Options(false, true, true);
        assertEquals(2, TextSearch.findAll("cat cats dog", "cat|dog", o).size());
    }

    @Test
    void leCorrispondenzeVuoteSiIgnorano() {
        var o = new TextSearch.Options(false, false, true);
        assertEquals(List.of(new TextSearch.Match(1, 3)), TextSearch.findAll("baab", "a*", o));
        assertTrue(TextSearch.findAll("abc", "^", o).isEmpty());
    }

    @Test
    void unaRicercaVuotaNonTrovaNiente() {
        assertTrue(TextSearch.findAll("abc", "", PLAIN).isEmpty());
    }

    @Test
    void unaRegexNonValidaSiSegnala() {
        assertThrows(PatternSyntaxException.class,
                () -> TextSearch.findAll("abc", "(", new TextSearch.Options(false, false, true)));
    }

    @Test
    void successivaEPrecedenteRicominciano() {
        List<TextSearch.Match> m = List.of(new TextSearch.Match(2, 4), new TextSearch.Match(10, 12),
                new TextSearch.Match(20, 22));
        assertEquals(0, TextSearch.indexAtOrAfter(m, 0));
        assertEquals(0, TextSearch.indexAtOrAfter(m, 2));
        assertEquals(1, TextSearch.indexAtOrAfter(m, 3));
        assertEquals(0, TextSearch.indexAtOrAfter(m, 21));
        assertEquals(2, TextSearch.indexBefore(m, 0));
        assertEquals(2, TextSearch.indexBefore(m, 2));
        assertEquals(0, TextSearch.indexBefore(m, 10));
        assertEquals(2, TextSearch.indexBefore(m, 99));
        assertEquals(-1, TextSearch.indexAtOrAfter(List.of(), 0));
        assertEquals(-1, TextSearch.indexBefore(List.of(), 0));
    }

    @Test
    void sostituisceTuttoLetteralmente() {
        TextSearch.ReplaceResult r = TextSearch.replaceAll("a$b a$b", "a$b", "$1\\", PLAIN);
        assertEquals("$1\\ $1\\", r.text());
        assertEquals(2, r.count());
    }

    @Test
    void sostituisceTuttoConIGruppiDellaRegex() {
        var o = new TextSearch.Options(false, false, true);
        TextSearch.ReplaceResult r = TextSearch.replaceAll("x=1, y=22", "(\\w)=(\\d+)", "$2:$1", o);
        assertEquals("1:x, 22:y", r.text());
        assertEquals(2, r.count());
    }

    @Test
    void sostituireTuttoSaltaLeCorrispondenzeVuote() {
        var o = new TextSearch.Options(false, false, true);
        TextSearch.ReplaceResult r = TextSearch.replaceAll("baab", "a*", "-", o);
        assertEquals("b-b", r.text());
        assertEquals(1, r.count());
    }

    @Test
    void laSostituzioneDiUnaCorrispondenzaUsaIGruppi() {
        var o = new TextSearch.Options(false, false, true);
        String text = "a=1 b=2";
        List<TextSearch.Match> m = TextSearch.findAll(text, "(\\w)=(\\d)", o);
        assertEquals("2-b", TextSearch.replacementFor(text, m.get(1), "(\\w)=(\\d)", "$2-$1", o));
        assertEquals("$2-$1", TextSearch.replacementFor(text, m.get(1), "b=2", "$2-$1", PLAIN));
    }

    @Test
    void unaCorrispondenzaNonPiuValidaSiRifiuta() {
        var o = new TextSearch.Options(false, false, true);
        assertThrows(IllegalArgumentException.class,
                () -> TextSearch.replacementFor("abc", new TextSearch.Match(0, 2), "b", "x", o));
    }

    /** Il tratto cambiato basta a rifare il testo, anche oltre il limite delle corrispondenze elencate. */
    @Test
    void ilTrattoSostituitoArrivaAllUltimaCorrispondenzaOltreIlLimite() {
        for (int n : new int[] {TextSearch.MAX_MATCHES - 1, TextSearch.MAX_MATCHES, TextSearch.MAX_MATCHES + 1}) {
            String text = "-- " + "x".repeat(n - 2) + "\nSELECT '15x' AS codice, 'x' AS altro;\n";
            for (String by : List.of("", "y", "lungo")) {
                for (boolean regex : new boolean[] {false, true}) {
                    String expected = "-- " + by.repeat(n - 2) + "\nSELECT '15" + by + "' AS codice, '" + by
                            + "' AS altro;\n";
                    var o = new TextSearch.Options(true, false, regex);
                    TextSearch.ReplaceResult r = TextSearch.replaceAll(text, regex ? "(x)" : "x", by, o);
                    assertEquals(n, r.count());
                    assertEquals(3, r.start());
                    assertEquals(text.lastIndexOf('x') + 1, r.end());
                    // assertTrue: con testi così lunghi il messaggio di assertEquals sarebbe illeggibile.
                    assertTrue(expected.equals(r.text()), n + " «" + by + "» regex=" + regex);
                }
            }
        }
    }

    @Test
    void unGruppoInesistenteNellaSostituzioneSiRifiuta() {
        var o = new TextSearch.Options(false, false, true);
        String text = "SELECT nome FROM clienti";
        TextSearch.Match m = TextSearch.findAll(text, "(nome)", o).getFirst();
        for (String wrong : List.of("$2", "${altro}", "$", "\\")) {
            assertThrows(IllegalArgumentException.class, () -> TextSearch.replaceAll(text, "(nome)", wrong, o), wrong);
            assertThrows(IllegalArgumentException.class,
                    () -> TextSearch.replacementFor(text, m, "(nome)", wrong, o), wrong);
        }
        assertEquals("SELECT <nome> FROM clienti", TextSearch.replaceAll(text, "(nome)", "<$1>", o).text());
    }
}
