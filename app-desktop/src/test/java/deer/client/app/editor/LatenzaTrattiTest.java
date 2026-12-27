package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.perf.Phase;
import deer.client.core.perf.PerfTrace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** I tratti della prova perf-latenza: ogni ms finisce in un solo gruppo. */
class LatenzaTrattiTest {
    private static final long MS = 1_000_000;

    private static PerfTrace.Execution editor(long origin) {
        long[] at = {0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 30, 31, 31, 35, 35, 37, 38, 60, 64, 70};
        List<PerfTrace.Execution.Step> steps = new ArrayList<>();
        for (int i = 0; i < FasiSmoke.EDITOR.size(); i++) {
            Phase p = FasiSmoke.EDITOR.get(i);
            steps.add(new PerfTrace.Execution.Step(p, at[i] * MS, p == Phase.CONVERSION ? 2 * MS : 0));
        }
        return new PerfTrace.Execution(7, "editor", null, null, null, steps, origin);
    }

    @Test
    void i_tratti_seguono_le_fasi_e_l_ingresso_parte_dall_evento() {
        Map<String, Double> t = LatenzaSmoke.segments(editor(1_000 * MS), 997 * MS);
        assertEquals(3.0, t.get("ingresso"));
        assertEquals(5.0, t.get("preparazione"));
        assertEquals(1.0, t.get("coda"));
        assertEquals(2.0, t.get("cursore_precedente"));
        assertEquals(10.0, t.get("prima_dell_invio"));
        assertEquals(20.0, t.get("database"));
        assertEquals(1.0, t.get("metadati"));
        assertEquals(2.0, t.get("driver"));
        assertEquals(2.0, t.get("conversione"));
        assertEquals(2.0, t.get("ritorno_fx"));
        assertEquals(23.0, t.get("rendering"));
        assertEquals(4.0, t.get("interattiva"));
        assertEquals(67.0, t.get("totale"));
    }

    @Test
    void i_quattro_gruppi_sommano_il_totale() {
        Map<String, Double> t = LatenzaSmoke.segments(editor(1_000 * MS), 997 * MS);
        double groups = t.get("gruppo_client") + t.get("gruppo_driver") + t.get("gruppo_database")
                + t.get("gruppo_rendering");
        assertEquals(t.get("totale"), groups, 1e-9);
        assertEquals(17.0, t.get("gruppo_client"));
        assertEquals(3.0, t.get("gruppo_driver"));
        assertEquals(27.0, t.get("gruppo_rendering"));
    }

    @Test
    void le_righe_della_tabella_sono_le_stesse_a_ogni_corsa() {
        assertEquals(LatenzaSmoke.row(42), LatenzaSmoke.row(42));
        assertEquals(7, LatenzaSmoke.row(1).size());
    }
}
