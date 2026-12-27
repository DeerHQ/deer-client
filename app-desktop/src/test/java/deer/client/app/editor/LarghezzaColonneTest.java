package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** La larghezza iniziale delle colonne della griglia. */
class LarghezzaColonneTest {
    private static final ColumnInfo ID = new ColumnInfo("id", "INTEGER", Types.INTEGER);

    private static List<List<Object>> rows(Object... values) {
        List<List<Object>> rows = new ArrayList<>();
        for (Object v : values) {
            rows.add(Arrays.asList(v));
        }
        return rows;
    }

    @Test
    void maiLaLarghezzaPredefinitaDiTableView() {
        // A 80 px TableView misurerebbe ogni valore con una cella vera e il suo CSS.
        double w = ResultsView.initialWidth(ID, 0, rows(1L, 2L, null));
        assertNotEquals(80.0, w);
        assertEquals(84.0, w);
    }

    @Test
    void unValoreLungoAllargaLaColonnaFinoAlMassimo() {
        ColumnInfo nome = new ColumnInfo("nome", "VARCHAR", Types.VARCHAR);
        assertEquals(20 * 7.5 + 28, ResultsView.initialWidth(nome, 0, rows("x".repeat(20))));
        assertEquals(320.0, ResultsView.initialWidth(nome, 0, rows("x".repeat(500))));
    }

    @Test
    void contaSoloIPrimiTrentaValori() {
        List<List<Object>> rows = rows(new Object[30]);
        rows.add(List.of("x".repeat(40)));
        assertEquals(84.0, ResultsView.initialWidth(ID, 0, rows));
    }

    @Test
    void unNomeLungoContaComeIValori() {
        ColumnInfo lungo = new ColumnInfo("data_ultimo_aggiornamento", "TIMESTAMP", Types.TIMESTAMP);
        double w = ResultsView.initialWidth(lungo, 0, List.of());
        assertTrue(w > 200 && w <= 320, "larghezza " + w);
    }
}
