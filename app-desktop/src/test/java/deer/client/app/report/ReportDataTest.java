package deer.client.app.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReportDataTest {
    @Test
    void dueLivelliDiGruppoConSubtotaliEColori() {
        var part = ReportData.part("", List.of("zona", "citta", "importo"),
                List.of(List.of("nord", "b", "2.5"), List.of("nord", "a", "1"), List.of("sud", "c", "4")),
                List.of("zona", "citta"), List.of("importo"), "Totale",
                List.of(new ReportDefinition.Highlight("importo", ">", "2", "red")), null, false, true);
        var totals = part.rows().stream().filter(r -> r.kind() != ReportData.Kind.DATA
                && r.kind() != ReportData.Kind.BREAK).map(r -> r.cells().get(2)).toList();
        assertEquals(List.of("1", "2.5", "3.5", "4", "4", "7.5"), totals);
        assertTrue(part.rows().stream().anyMatch(r -> r.kind() == ReportData.Kind.BREAK));
        assertEquals("red", part.rows().stream().filter(r -> r.kind() == ReportData.Kind.DATA).toList().get(1)
                .colors().get(2));
    }

    @Test
    void iValoriDelModuloSiControllanoERestanoValori() {
        var field = new ReportDefinition.Field("n", "", "integer", true, "1", "10", "", "");
        assertEquals("form.invalid.required", field.problem("").orElseThrow());
        assertEquals("form.invalid.range", field.problem("11").orElseThrow());
        assertEquals("form.invalid.number", field.problem("1 or 1=1").orElseThrow());
        var bound = ReportDefinition.bind("select * from t where a = :a",
                Map.of("a", "x' or '1'='1"), deer.client.sql.SqlFlavor.STANDARD);
        assertEquals("select * from t where a = ?", bound.sql());
        assertEquals(List.of("x' or '1'='1"), bound.values());
    }
}
