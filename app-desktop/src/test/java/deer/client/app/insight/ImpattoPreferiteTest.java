package deer.client.app.insight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.impact.Finding;
import deer.client.analysis.impact.ImpactAnalysis;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.app.features.SqlTemplate;
import deer.client.app.sqleditor.FavoriteQueries;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ImpattoPreferiteTest {
    @Test
    void lAnalisiDiImpattoCercaAncheNelleQueryPreferite() {
        Map<String, String> saved = ImpactDialog.savedSql(
                List.of(new SqlTemplate("Totali", "", "select sum(importo) from ordini")),
                List.of(new FavoriteQueries.Favorite(null, "Ordini del cliente", "",
                        "select * from ordini where cliente_id = :cliente", null),
                        new FavoriteQueries.Favorite(null, "Totali", "", "select 1", "c1")));
        // Una preferita con lo stesso nome di un modello non lo copre.
        assertEquals(3, saved.size());
        List<Finding> found = ImpactAnalysis.savedSql(saved, new ImpactTarget(null, null, "ordini", null));
        assertEquals(2, found.size());
        assertTrue(found.stream().anyMatch(f -> f.name().contains("Ordini del cliente")));
        assertTrue(found.stream().allMatch(f -> f.category() == Finding.Category.SAVED_SQL));
    }
}
