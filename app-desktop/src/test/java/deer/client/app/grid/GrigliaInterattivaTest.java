package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.engine.DataEditor;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GrigliaInterattivaTest {

    private static List<Object> row(Object... v) {
        return Arrays.asList(v);
    }

    @Test
    void ilFiltroRapidoNascondeOEvidenziaInTutteLeColonneOInUna() {
        List<Object> ada = row(1, "Ada", "Londra");
        List<Object> grace = row(2, "Grace", null);
        QuickFilter all = new QuickFilter(" LON ", -1, true);
        assertTrue(all.keeps(ada));
        assertFalse(all.keeps(grace));
        QuickFilter onlyName = new QuickFilter("lon", 1, true);
        assertFalse(onlyName.keeps(ada), "«Londra» è nella colonna 2, non nella 1");
        QuickFilter highlight = new QuickFilter("lon", -1, false);
        assertTrue(highlight.keeps(grace), "evidenziando nessuna riga sparisce");
        assertTrue(highlight.highlights(2, "Londra"));
        assertFalse(highlight.highlights(1, "Ada"));
        assertFalse(new QuickFilter("lon", 1, false).highlights(2, "Londra"));
        assertFalse(all.cellMatches(null));
        assertTrue(QuickFilter.NONE.keeps(grace));
        assertTrue(new QuickFilter("2", 0, true).keeps(grace));
    }

    @Test
    void leColonneVuoteSonoQuelleSoloNullOSpazi() {
        List<List<Object>> rows = List.of(row(1, null, "", "x"), row(2, null, "  ", null));
        assertEquals(Set.of(1, 2), EmptyColumns.find(rows, 4));
        assertTrue(EmptyColumns.find(List.of(), 3).isEmpty());
        assertTrue(EmptyColumns.isEmpty(" "));
        assertFalse(EmptyColumns.isEmpty(0));
    }

    @Test
    void unaPaginaInPiuGuardaSoloLeRigheNuove() {
        List<List<Object>> rows = new java.util.ArrayList<>(List.of(row(1, null, "", "x"), row(2, null, " ", null)));
        Set<Integer> empty = EmptyColumns.extend(Set.of(), -1, rows, 4);
        assertEquals(Set.of(1, 2), empty);
        // Una riga già guardata che cambia non conta: si guardano solo le nuove.
        rows.set(0, row(1, "pieno", "", "x"));
        rows.add(row(3, null, "ora c'e'", null));
        assertEquals(Set.of(1), EmptyColumns.extend(empty, 2, rows, 4));
        // Nessuna riga nuova: lo stesso insieme. Meno righe di quelle guardate: da capo.
        assertSame(empty, EmptyColumns.extend(empty, 2, rows.subList(0, 2), 4));
        assertEquals(Set.of(2), EmptyColumns.extend(empty, 5, rows.subList(0, 2), 4));
        // Un risultato senza righe non ha colonne vuote: le prime righe si guardano tutte.
        assertEquals(Set.of(1, 2), EmptyColumns.extend(Set.of(), 0, List.of(row(1, null, "", "x")), 4));
    }

    @Test
    void annullaERipetiAPiuLivelli() {
        EditHistory<String> h = new EditHistory<>(3);
        h.record("s0");
        h.record("s1");
        h.record("s2");
        assertEquals("s2", h.undo("s3").orElseThrow());
        assertEquals("s1", h.undo("s2").orElseThrow());
        assertEquals("s2", h.redo("s1").orElseThrow());
        assertEquals("s3", h.redo("s2").orElseThrow());
        assertTrue(h.redo("s3").isEmpty());
        h.undo("s3");
        h.record("altro");
        assertFalse(h.canRedo(), "un'azione nuova svuota i passi da ripetere");
        h.record("a");
        h.record("b");
        assertEquals(3, h.undoSize(), "i passi più vecchi si dimenticano");
        h.clear();
        assertFalse(h.canUndo());
    }

    @Test
    void laDivisioneInBloccoNonPerdeLeUnitaDiUnInteroLungo() {
        assertEquals("1000000000000000001", divided(2_000_000_000_000_000_002L, "2"));
        assertEquals("4611686018427387903.5", divided(Long.MAX_VALUE, "2"));
        assertEquals("1234567890123456789.012345", divided(new BigDecimal("1234567890123456789012.345"), "1000"));
        // Periodico: arrotondato, ma mai nella parte intera, che altrimenti si salverebbe sbagliata.
        assertEquals("666666666666666667.3333333", divided(2_000_000_000_000_000_002L, "3"));
        assertEquals("3.333333333333333", divided(10, "3"));
        assertEquals("0.0009765625", divided(1, "1024"));
    }

    private static Object divided(Object value, String by) {
        return BulkEdit.arithmetic(BulkEdit.Operator.DIVIDE, new BigDecimal(by)).apply(value).text();
    }

    @Test
    void laModificaInBloccoCalcolaIlTestoNuovo() {
        assertEquals(new BulkEdit.Outcome(true, "x"), BulkEdit.set("x").apply("y"));
        assertFalse(BulkEdit.set("x").apply("x").changed());
        assertEquals(new BulkEdit.Outcome(true, null), BulkEdit.of(BulkEdit.Kind.NULL).apply("y"));
        assertFalse(BulkEdit.of(BulkEdit.Kind.NULL).apply(null).changed());
        assertEquals(DataEditor.DEFAULT_MARKER, BulkEdit.of(BulkEdit.Kind.DEFAULT).apply(1).text());
        assertEquals("Roma Nord", BulkEdit.replace("sud", "Nord", false, true).apply("Roma SUD").text());
        assertFalse(BulkEdit.replace("sud", "Nord", false, false).apply("Roma SUD").changed());
        assertEquals("2026/01/05", BulkEdit.replace("(\\d+)-(\\d+)-(\\d+)", "$1/$2/$3", true, false)
                .apply("2026-01-05").text());
        assertEquals("a$b", BulkEdit.replace(".", "$", false, false).apply("a.b").text());
        assertEquals("[Ada]", BulkEdit.affix("[", "]").apply("Ada").text());
        assertFalse(BulkEdit.affix("[", "]").apply(null).changed(), "NULL resta NULL");
        assertEquals("16.5", BulkEdit.arithmetic(BulkEdit.Operator.ADD, new BigDecimal("1.5")).apply(15).text());
        assertEquals("30", BulkEdit.arithmetic(BulkEdit.Operator.MULTIPLY, BigDecimal.TWO).apply(15.0).text());
        assertEquals("5", BulkEdit.arithmetic(BulkEdit.Operator.DIVIDE, new BigDecimal("3")).apply("15").text());
        assertFalse(BulkEdit.arithmetic(BulkEdit.Operator.ADD, BigDecimal.ONE).apply("abc").changed());
        assertThrows(IllegalArgumentException.class, () -> BulkEdit.arithmetic(BulkEdit.Operator.DIVIDE,
                BigDecimal.ZERO).validate());
        assertThrows(IllegalArgumentException.class, () -> BulkEdit.replace("(", "", true, false).validate());
        assertThrows(IllegalArgumentException.class, () -> BulkEdit.replace("", "", false, false).validate());
    }

    @Test
    void trovaCercaNelleCelleInOrdineESostituisce() {
        List<List<Object>> rows = List.of(row(1, "Ada", "Londra"), row(2, "Grace", null), row(3, "ada", "Lond"));
        List<GridFind.Match> m = new GridFind("ada", false, false, false).find(rows, List.of(0, 1, 2));
        assertEquals(List.of(new GridFind.Match(0, 1), new GridFind.Match(2, 1)), m);
        assertEquals(1, new GridFind("ada", false, true, false).find(rows, List.of(1)).size());
        assertEquals(List.of(new GridFind.Match(2, 2)), new GridFind("Lond", false, false, true).find(rows,
                List.of(1, 2)));
        assertEquals(List.of(new GridFind.Match(1, 0)), new GridFind("^2$", true, false, false).find(rows,
                List.of(0)));
        assertNotNull(new GridFind("[", true, false, false).problem());
        assertTrue(new GridFind("[", true, false, false).find(rows, List.of(1)).isEmpty());
        assertEquals("bdb", new GridFind("a", false, false, false).replace("Ada", "b"));
        assertEquals("Ldra-on", new GridFind("(on)(dra)", true, false, false).replace("Londra", "$2-$1"));
        assertEquals("$1", new GridFind("Ada", false, false, false).replace("Ada", "$1"));
        assertFalse(new GridFind("x", false, false, false).matches(null));
        assertNull(new GridFind("a", false, false, false).problem());
    }
}
