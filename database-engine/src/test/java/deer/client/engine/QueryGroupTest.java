package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class QueryGroupTest {
    @Test
    void leQueryDiViseERoutine() {
        assertEquals("SELECT a AS b FROM t", QueryExtractor.viewQuery("CREATE VIEW v AS\nSELECT a AS b FROM t;",
                SqlFlavor.POSTGRESQL));
        assertEquals(List.of("SELECT a FROM t WHERE k = 1", "DELETE FROM t"), QueryExtractor.statements(
                "BEGIN SELECT a INTO v FROM t WHERE k = 1; DELETE FROM t; END;", SqlFlavor.ORACLE).stream()
                .map(s -> s.replaceAll("\\s+", " ")).toList());
    }

    @Test
    void ilLimiteDiSpazioNonSiSupera() {
        var chosen = IndexBudget.select(List.of(60L, 50L, 30L), n -> n, 100);
        assertEquals(List.of(60L, 30L), chosen.kept());
        assertEquals(List.of(50L), chosen.excluded());
    }
}
