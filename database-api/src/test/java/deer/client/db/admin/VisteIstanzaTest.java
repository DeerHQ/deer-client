package deer.client.db.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VisteIstanzaTest {
    private static Map<String, String> switches(String day, String hour, String n) {
        return Map.of("DAY", day, "HOUR", hour, "SWITCHES", n);
    }

    @Test
    void neiGiorniDiCambioDOraIlTotaleRestaGiusto() {
        // Primavera: l'ora 02 non c'è. Autunno: la query somma le due ore 02.
        List<List<String>> grid = InstanceViews.grid(List.of(switches("2026-03-29", "01", "2"),
                switches("2026-03-29", "03", "1"), switches("2026-10-25", "02", "5")));
        assertEquals(List.of("2026-10-25", "5"), grid.get(0).subList(0, 2));
        assertEquals(List.of("2026-03-29", "3"), grid.get(1).subList(0, 2));
        assertEquals("", grid.get(1).get(4));
        assertEquals("5", grid.get(0).get(4));
    }

    @Test
    void lAreaSiSegnalaPrimaCheSiaPiena() {
        Map<String, String> row = Map.of("NAME", "fra", "LIMIT_MB", "1000", "USED_MB", "950",
                "RECLAIMABLE_MB", "50", "MB_PER_HOUR", "10");
        assertEquals(List.of(InstanceText.RECOVERY_NEARLY_FULL, InstanceText.RECOVERY_HOURS_LEFT),
                InstanceViews.recoveryWarnings(List.of(row)).stream().map(e -> e.code()).toList());
        assertEquals(List.of(), InstanceViews.recoveryWarnings(List.of(Map.of("NAME", "fra", "LIMIT_MB", "1000",
                "USED_MB", "900", "RECLAIMABLE_MB", "600", "MB_PER_HOUR", "1"))));
    }
}
