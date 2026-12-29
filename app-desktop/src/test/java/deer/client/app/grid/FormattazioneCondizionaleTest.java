package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Barre, scale di colore e icone calcolate dal minimo e dal massimo delle righe caricate. */
class FormattazioneCondizionaleTest {
    private static final List<ColumnInfo> COLUMNS = List.of(new ColumnInfo("nome", "text", Types.VARCHAR),
            new ColumnInfo("importo", "real", Types.REAL));
    private static final List<List<Object>> ROWS = List.of(Arrays.asList("a", 0), Arrays.asList("b", 50),
            Arrays.asList("c", 100), Arrays.asList("d", null));

    private static ConditionalFormats with(ConditionalFormat... f) {
        ConditionalFormats formats = new ConditionalFormats();
        formats.setFormats(List.of(f));
        formats.update(COLUMNS, ROWS);
        return formats;
    }

    @Test
    void laBarraELungaQuantoIlValoreNellIntervallo() {
        ConditionalFormats f = with(ConditionalFormat.of("importo", ConditionalFormat.Kind.DATA_BAR));
        assertArrayEquals(new double[] {0, 100}, f.range("importo"));
        assertTrue(f.look("importo", 50).style().contains("50.0%"), f.look("importo", 50).style());
        assertTrue(f.look("importo", 100).style().contains("100.0%"));
        assertTrue(f.look("importo", 0).style().contains("2.0%"), "il minimo ha almeno un filo");
        assertSame(ConditionalFormats.Look.NONE, f.look("importo", null));
        assertSame(ConditionalFormats.Look.NONE, f.look("nome", "a"));
    }

    @Test
    void leScaleMescolanoIColori() {
        ConditionalFormats two = with(new ConditionalFormat("importo", ConditionalFormat.Kind.TWO_COLOR_SCALE,
                "#000000", "#000000", "#ffffff"));
        assertTrue(two.look("importo", 50).style().contains("rgba(128,128,128,0.45)"), two.look("importo", 50).style());
        ConditionalFormats three = with(new ConditionalFormat("importo", ConditionalFormat.Kind.THREE_COLOR_SCALE,
                "#ff0000", "#00ff00", "#0000ff"));
        assertTrue(three.look("importo", 50).style().contains("rgba(0,255,0,"));
        assertTrue(three.look("importo", 0).style().contains("rgba(255,0,0,"));
        assertTrue(three.look("importo", 100).style().contains("rgba(0,0,255,"));
        assertArrayEquals(new int[] {128, 128, 0}, ConditionalFormats.mix("#ff0000", "#00ff00", 0.5));
    }

    @Test
    void leIconeDiconoInQualeTerzoCadeIlValore() {
        ConditionalFormats f = with(ConditionalFormat.of("importo", ConditionalFormat.Kind.ICONS));
        assertEquals(ConditionalFormats.IconLevel.LOW, f.look("importo", 10).icon());
        assertEquals(ConditionalFormats.IconLevel.MIDDLE, f.look("importo", 50).icon());
        assertEquals(ConditionalFormats.IconLevel.HIGH, f.look("importo", 90).icon());
        assertEquals(ConditionalFormat.GREEN, f.look("importo", 90).iconColor());
        assertEquals("", f.look("importo", 90).style(), "le icone non cambiano lo sfondo");
    }

    @Test
    void barraEIconeSiSommanoSullaStessaColonna() {
        ConditionalFormats f = with(ConditionalFormat.of("importo", ConditionalFormat.Kind.DATA_BAR),
                ConditionalFormat.of("importo", ConditionalFormat.Kind.ICONS));
        ConditionalFormats.Look look = f.look("importo", 100);
        assertTrue(look.style().contains("linear-gradient"));
        assertEquals(ConditionalFormats.IconLevel.HIGH, look.icon());
    }

    @Test
    void unaPaginaInPiuAllargaLIntervalloSenzaRileggereLeAltre() {
        ConditionalFormats f = with(ConditionalFormat.of("importo", ConditionalFormat.Kind.DATA_BAR));
        // Dentro l'intervallo: non cambia niente, le celle non si ridisegnano.
        assertFalse(f.extend(COLUMNS, List.of(Arrays.asList("e", 30), Arrays.asList("f", null))));
        assertArrayEquals(new double[] {0, 100}, f.range("importo"));
        assertTrue(f.extend(COLUMNS, List.of(Arrays.asList("g", 200))));
        assertArrayEquals(new double[] {0, 200}, f.range("importo"));
        // Lo stesso risultato che rileggendo tutte le righe.
        ConditionalFormats all = new ConditionalFormats();
        all.setFormats(f.formats());
        List<List<Object>> rows = new java.util.ArrayList<>(ROWS);
        rows.add(Arrays.asList("g", 200));
        all.update(COLUMNS, rows);
        assertArrayEquals(all.range("importo"), f.range("importo"));
    }

    @Test
    void unaColonnaSenzaNumeriOConUnSoloValoreNonSiRompe() {
        ConditionalFormats f = new ConditionalFormats();
        f.setFormats(List.of(ConditionalFormat.of("importo", ConditionalFormat.Kind.DATA_BAR)));
        f.update(COLUMNS, List.of(Arrays.asList("a", null)));
        assertNull(f.range("importo"));
        f.update(COLUMNS, List.of(Arrays.asList("a", 7)));
        assertTrue(f.look("importo", 7).style().contains("100.0%"));
    }

    @Test
    void unColoreNonValidoSiRifiuta() {
        assertThrows(IllegalArgumentException.class, () -> new ConditionalFormat("x",
                ConditionalFormat.Kind.DATA_BAR, "red", "#000000", "#000000"));
        assertThrows(IllegalArgumentException.class, () -> new ConditionalFormat("x",
                ConditionalFormat.Kind.DATA_BAR, "#12345", "#000000", "#000000"));
    }

    /** In un {@code double} i due numeri sono lo stesso, e tutti e due sembravano il massimo. */
    @Test
    void dueInteriVicinissimiHannoIconeDiverse() {
        long low = 9007199254740992L;
        ConditionalFormats f = new ConditionalFormats();
        f.setFormats(List.of(ConditionalFormat.of("importo", ConditionalFormat.Kind.ICONS)));
        f.update(COLUMNS, List.of(Arrays.asList("a", low)));
        assertTrue(f.extend(COLUMNS, List.of(Arrays.asList("b", low + 1))));
        assertEquals(ConditionalFormats.IconLevel.LOW, f.look("importo", low).icon());
        assertEquals(ConditionalFormats.IconLevel.HIGH, f.look("importo", low + 1).icon());
        f.update(COLUMNS, List.of(Arrays.asList("a", 1e300), Arrays.asList("b", 1e-300)));
        assertEquals(ConditionalFormats.IconLevel.LOW, f.look("importo", 5).icon());
    }
}
