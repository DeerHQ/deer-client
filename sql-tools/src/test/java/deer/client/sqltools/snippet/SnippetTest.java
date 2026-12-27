package deer.client.sqltools.snippet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sqltools.snippet.SnippetSession.Edit;
import deer.client.sqltools.snippet.SnippetText.Expansion;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SnippetTest {
    @Test
    void iSegnapostoNumeratiDiventanoPuntiDiSosta() {
        Expansion e = SnippetText.expand("SELECT ${2:colonne} FROM ${1:tabella} WHERE ${0}", Map.of());
        assertEquals("SELECT colonne FROM tabella WHERE ", e.text());
        assertEquals(List.of("1", "2"), e.stops().stream().map(SnippetText.Stop::key).toList());
        assertArrayEquals(new int[] {20, 27}, e.stops().get(0).ranges().getFirst());
        assertEquals(e.text().length(), e.exit());
    }

    @Test
    void loStessoNumeroSiRipeteConLoStessoTesto() {
        Expansion e = SnippetText.expand("${1:t}.id = ${1}.x AND $1 > 0", Map.of());
        assertEquals("t.id = t.x AND t > 0", e.text());
        assertEquals(3, e.stops().getFirst().ranges().size());
    }

    @Test
    void unNumeroTroppoGrandeRestaTesto() {
        String template = "SELECT ${2147483648:42}, '$9999999999', ${999999999999}, ${2147483647:x}";
        Expansion e = SnippetText.expand(template, Map.of());
        assertEquals("SELECT ${2147483648:42}, '$9999999999', ${999999999999}, x", e.text());
        assertEquals(List.of("2147483647"), e.stops().stream().map(SnippetText.Stop::key).toList());
    }

    @Test
    void iModelliDiPrimaContinuanoAFunzionare() {
        Expansion e = SnippetText.expand("SELECT * FROM ${table}\nWHERE ${column} = ${cursor};", Map.of());
        assertEquals("SELECT * FROM table\nWHERE column = ;", e.text());
        assertEquals(List.of("table", "column"), e.stops().stream().map(SnippetText.Stop::key).toList());
        assertEquals(e.text().indexOf(" = ") + 3, e.exit());
        Expansion known = SnippetText.expand("SELECT * FROM ${table}$$", Map.of("table", "clienti"));
        assertEquals("SELECT * FROM clienti$", known.text());
        assertTrue(known.stops().isEmpty());
    }

    @Test
    void tabPassaTraIPuntiEPoiEsce() {
        Expansion e = SnippetText.expand("A ${1:x} B ${2:y} C${0}", Map.of());
        SnippetSession s = new SnippetSession(e, 10);
        assertArrayEquals(new int[] {12, 13}, s.move(true));
        assertArrayEquals(new int[] {16, 17}, s.move(true));
        assertArrayEquals(new int[] {12, 13}, s.move(false));
        s.move(true);
        assertArrayEquals(new int[] {19, 19}, s.move(true));
        assertFalse(s.active());
    }

    @Test
    void scrivereNelPrimoRispecchiaNegliAltri() {
        Expansion e = SnippetText.expand("${1:t} JOIN x ON ${1}.id = ${2:z}", Map.of());
        String text = e.text();
        SnippetSession s = new SnippetSession(e, 0);
        int[] first = s.move(true);
        // Si scrive «ordini» sopra il segnaposto selezionato.
        text = text.substring(0, first[0]) + "ordini" + text.substring(first[1]);
        List<Edit> edits = s.edited(first[0], 1, "ordini", text);
        assertEquals(1, edits.size());
        for (Edit ed : edits) {
            text = text.substring(0, ed.start()) + ed.text() + text.substring(ed.end());
            s.mirrored(ed);
        }
        assertEquals("ordini JOIN x ON ordini.id = z", text);
        int[] second = s.move(true);
        assertEquals("z", text.substring(second[0], second[1]));
    }

    /** Due segnaposto vuoti affiancati e ripetuti: ognuno tiene il suo posto. */
    @Test
    void dueSegnapostoVuotiAffiancatiRipetutiRestanoDistinti() {
        for (String template : List.of("'$1$2' '$1$2'${0}", "'${1:}${2:}' '${1}${2}'${0}")) {
            Expansion e = SnippetText.expand(template, Map.of());
            StringBuilder text = new StringBuilder(e.text());
            SnippetSession s = new SnippetSession(e, 0);
            type(s, text, s.move(true), "MN");
            type(s, text, s.move(true), "19");
            assertEquals("'MN19' 'MN19'", text.toString(), template);
            assertEquals(text.length(), s.move(true)[0]);
        }
        Expansion twice = SnippetText.expand("$1 [$1$1] $2", Map.of());
        StringBuilder text = new StringBuilder(twice.text());
        SnippetSession s = new SnippetSession(twice, 0);
        type(s, text, s.move(true), "a");
        type(s, text, s.move(true), "z");
        assertEquals("a [aa] z", text.toString());
    }

    private static void type(SnippetSession s, StringBuilder text, int[] at, String value) {
        text.replace(at[0], at[1], value);
        s.edited(at[0], at[1] - at[0], value, text.toString());
        for (Edit ed : s.pending(text.toString())) {
            text.replace(ed.start(), ed.end(), ed.text());
            s.mirrored(ed);
        }
    }

    /** Due modifiche in un colpo solo: il testo le ha già tutte, le ripetizioni si chiedono alla fine. */
    @Test
    void piuModificheInUnColpoSiContanoPrimaDiRispecchiare() {
        SnippetSession s = new SnippetSession(SnippetText.expand("${1:abc} ${1}", Map.of()), 8);
        s.move(true);
        // Prima di tutto si toglie il segnaposto, poi le otto lettere davanti: resta solo « abc».
        assertTrue(s.moved(8, 3, 0));
        assertFalse(s.moved(0, 8, 0));
        List<Edit> edits = s.pending(" abc");
        assertEquals(List.of(new Edit(1, 4, "", 1)), edits);
    }

    @Test
    void unaModificaFuoriDaiPuntiSpostaGliIntervalli() {
        Expansion e = SnippetText.expand("x ${1:a} y", Map.of());
        SnippetSession s = new SnippetSession(e, 5);
        s.move(true);
        s.edited(0, 0, "abc", "abc" + "     x a y");
        assertTrue(s.active());
        assertArrayEquals(new int[] {10, 11}, s.ranges(0).orElseThrow().getFirst());
        s.edited(10, 1, "", "abc     x  y");
        assertTrue(s.active());
    }

    /** Più tasti prima di rispecchiare: si rispecchia una volta sola, sul testo di allora. */
    @Test
    void piuTastiPrimaDiRispecchiareNonToccanoIlTestoDopo() {
        Expansion e = SnippetText.expand("ON b.${c} = a.${c}${cursor};", Map.of());
        String tail = "\nSELECT 987654321;";
        SnippetSession s = new SnippetSession(e, 0);
        int[] r = s.move(true);
        StringBuilder text = new StringBuilder(e.text() + tail).replace(r[0], r[1], "");
        s.edited(r[0], r[1] - r[0], "", text.toString());
        String word = "cliente_id";
        for (int i = 0; i < word.length(); i++) {
            text.insert(r[0] + i, word.charAt(i));
            s.edited(r[0] + i, 0, word.substring(i, i + 1), text.toString());
            if (i % 3 == 2 || i == word.length() - 1) {
                for (Edit ed : s.pending(text.toString())) {
                    text.replace(ed.start(), ed.end(), ed.text());
                    s.mirrored(ed);
                }
            }
        }
        assertEquals("ON b.cliente_id = a.cliente_id;" + tail, text.toString());
        assertTrue(s.pending(text.toString()).isEmpty());
        int[] exit = s.move(true);
        assertEquals(text.indexOf(";"), exit[0]);
        assertTrue(s.pending("altro").isEmpty(), "sessione finita");
    }
}
