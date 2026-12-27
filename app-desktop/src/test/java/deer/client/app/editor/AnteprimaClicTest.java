package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.engine.ValueFormatter;
import deer.client.engine.ValueFormatter.Binary;
import java.sql.Types;
import org.junit.jupiter.api.Test;

/** Quali celle un clic mostra nel pannello «Valore», e che cosa si tiene dei valori riletti. */
class AnteprimaClicTest {
    private static final String CUT = "x".repeat(ValueFormatter.LOB_PREVIEW) + "…";

    @Test
    void siApronoSoloLeCelleCheNascondonoIlContenuto() {
        assertTrue(ClickPreview.hidesContent(new Binary(new byte[3], 3), Types.BLOB));
        assertTrue(ClickPreview.hidesContent(new ValueFormatter.Lob(false, 9000), Types.CLOB));
        assertTrue(ClickPreview.hidesContent("breve", Types.CLOB));
        assertTrue(ClickPreview.hidesContent(CUT, Types.VARCHAR));
        assertFalse(ClickPreview.hidesContent("breve", Types.VARCHAR));
        assertFalse(ClickPreview.hidesContent(42, Types.INTEGER));
        assertFalse(ClickPreview.hidesContent(null, Types.BLOB));
    }

    @Test
    void unValoreRilettoDeveContinuareQuelloCheSiVede() {
        Binary known = new Binary(new byte[] {1, 2}, 4);
        assertTrue(QueryCellLoader.continues(known, new Binary(new byte[] {1, 2, 3, 4}, 4)));
        assertFalse(QueryCellLoader.continues(known, new Binary(new byte[] {1, 9, 3, 4}, 4)));
        assertFalse(QueryCellLoader.continues(known, new Binary(new byte[] {1, 2, 3, 4, 5}, 5)));
        assertFalse(QueryCellLoader.continues(known, null));
        // «Duplica riga» rilegge i binari interi: arrivano come byte, non come anteprima.
        assertTrue(QueryCellLoader.continues(known, new byte[] {1, 2, 3, 4}));
        assertFalse(QueryCellLoader.continues(known, new byte[] {1, 9, 3, 4}));
        assertFalse(QueryCellLoader.continues(known, new byte[] {1, 2, 3}));
        assertTrue(QueryCellLoader.continues(CUT, "x".repeat(100_000)));
        assertFalse(QueryCellLoader.continues(CUT, "y".repeat(100_000)));
        assertFalse(QueryCellLoader.continues(CUT, "x"));
    }

    @Test
    void deiValoriRilettiRestanoGliUltimi() {
        RecentValues<Integer> values = new RecentValues<>();
        int third = (int) (RecentValues.MAX_BYTES / 3);
        for (int i = 0; i < 3; i++) {
            values.put(i, new Binary(new byte[third], third));
        }
        values.get(0);
        values.put(3, new Binary(new byte[third], third));
        assertTrue(values.containsKey(0) && values.containsKey(2) && values.containsKey(3));
        assertFalse(values.containsKey(1), "esce quello guardato da più tempo");
        values.put(4, null);
        assertTrue(values.containsKey(4), "anche un NULL riletto non si rilegge");
        values.clear();
        assertEquals(null, values.get(3));
        assertFalse(values.containsKey(3));
    }
}
