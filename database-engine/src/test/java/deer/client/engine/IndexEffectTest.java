package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.advisor.HypotheticalPlan;
import deer.client.db.advisor.IndexProposal;
import deer.client.db.advisor.PlanStep;
import deer.client.engine.IndexEffect.Effect;
import deer.client.engine.IndexEffect.Outcome;
import deer.client.engine.SlowQueryAnalysis.Slow;
import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class IndexEffectTest {
    private static HypotheticalPlan with(double cost, boolean used) {
        return new HypotheticalPlan(PlanStep.of(PlanStep.Kind.OTHER, "Scan", cost, 1, List.of()), used, 8_192);
    }

    private static Effect effect(Outcome outcome, double millis, boolean writes) {
        return new Effect(new Slow("SELECT 1", "", 1, millis), outcome, 10, 5, -1, writes, null);
    }

    @Test
    void lEsitoVieneDaiCostiSoloSeIlPianoUsaLIndice() {
        assertEquals(Outcome.BETTER, IndexEffect.outcome(100, with(10, true)));
        assertEquals(Outcome.WORSE, IndexEffect.outcome(100, with(130, true)));
        assertEquals(Outcome.SAME, IndexEffect.outcome(100, with(100.5, true)));
        assertEquals(Outcome.SAME, IndexEffect.outcome(100, with(10, false)), "la differenza viene da altro");
        assertEquals(Outcome.SAME, IndexEffect.outcome(0, with(0, true)));
        assertEquals(Outcome.SAME, IndexEffect.outcome(-1, with(10, true)), "senza un costo di prima non si confronta");
    }

    @Test
    void ilContoDiceQuantoPesanoLeQueryMigliorate() {
        assertEquals(new IndexEffect.Summary(2, 1, 2, 3, 1, 700, 1_000), IndexEffect.summary(List.of(
                effect(Outcome.BETTER, 600, false), effect(Outcome.MAY_HELP, 100, false),
                effect(Outcome.WORSE, 50, false), effect(Outcome.SAME, 50, true),
                effect(Outcome.NOT_PROPOSED, 50, false), effect(Outcome.FAILED, 50, false),
                effect(Outcome.NO_PLAN, 50, false), effect(Outcome.WAITING, 50, false))));
    }

    @Test
    void chiScriveNellaTabellaSiRiconosceDalTesto() {
        var index = new IndexProposal(new MetaNode(MetaKind.TABLE, "MOVIMENTI", null, "APP", null, null, "", false),
                List.of("A"), "", List.of());
        for (String sql : List.of("INSERT INTO movimenti VALUES (:1)", "DELETE FROM app.movimenti WHERE id = :1",
                "delete movimenti", "UPDATE \"APP\".\"MOVIMENTI\" m SET a = 1", "MERGE INTO movimenti USING x ON (1 = 1)"
                + " WHEN MATCHED THEN UPDATE SET a = 1", "INSERT ALL INTO altra VALUES (1) INTO movimenti VALUES (1)"
                + " SELECT 1 FROM dual", "WITH u AS (UPDATE ONLY movimenti SET a = 1 RETURNING *) SELECT * FROM u")) {
            assertTrue(IndexEffect.writes(new Slow(sql, "APP", 1, 1), index, SqlFlavor.ORACLE), sql);
        }
        for (String sql : List.of("INSERT INTO archivio SELECT * FROM movimenti", "SELECT * FROM movimenti FOR UPDATE",
                "SELECT * INTO copia FROM movimenti", "UPDATE \"movimenti\" SET a = 1", "DELETE FROM hr.movimenti",
                "SELECT 'DELETE FROM movimenti' FROM dual -- UPDATE movimenti")) {
            assertFalse(IndexEffect.writes(new Slow(sql, "APP", 1, 1), index, SqlFlavor.ORACLE), sql);
        }
        assertFalse(IndexEffect.writes(new Slow("DELETE FROM movimenti", "HR", 1, 1), index, SqlFlavor.ORACLE));
        assertTrue(IndexEffect.writes(new Slow("DELETE FROM movimenti", "", 1, 1), index, SqlFlavor.ORACLE));
    }
}
