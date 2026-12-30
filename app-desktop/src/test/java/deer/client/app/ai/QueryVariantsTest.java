package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.Proposal;
import deer.client.app.ai.QueryVariants.Checked;
import deer.client.app.ai.QueryVariants.Plan;
import deer.client.app.ai.QueryVariants.Verdict;
import deer.client.app.sqleditor.PlanTree;
import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class QueryVariantsTest {
    private static final Proposal P = new Proposal("perché", "SELECT 1");
    private static final ColumnInfo ID = new ColumnInfo("id", "int4", Types.INTEGER);
    private static final ColumnInfo NOME = new ColumnInfo("nome", "text", Types.VARCHAR);

    private static Plan plan(String cost, ColumnInfo... columns) {
        return new Plan(List.of(new PlanTree.Node("Seq Scan", cost, "1", "")), Optional.of(List.of(columns)));
    }

    private static Verdict verdict(Plan original, Plan variant) {
        return QueryVariants.compare(P, original, variant).verdict();
    }

    @Test
    void ilCostoDecideTraVersioniConLeStesseColonne() {
        Plan original = plan("100.00", ID, NOME);
        assertEquals(Verdict.CHEAPER, verdict(original, plan("9.5", ID, NOME)));
        assertEquals(Verdict.SAME_COST, verdict(original, plan("100", ID, NOME)));
        assertEquals(Verdict.COSTLIER, verdict(original, plan("100.01", ID, NOME)));
        assertEquals(Verdict.UNKNOWN_COST, verdict(original, plan("", ID, NOME)));
        assertEquals(Verdict.CHEAPER, verdict(plan("2M (100)", ID), plan("12K  (1)", ID)));
    }

    @Test
    void altreColonneContanoPiuDelCosto() {
        Plan original = plan("100", ID, NOME);
        assertEquals(Verdict.DIFFERENT_COLUMNS, verdict(original, plan("1", ID)));
        assertEquals(Verdict.DIFFERENT_COLUMNS, verdict(original, plan("1", NOME, ID)));
        assertEquals(Verdict.DIFFERENT_COLUMNS, verdict(original,
                plan("1", new ColumnInfo("id", "int8", Types.BIGINT), NOME)));
        assertEquals(Verdict.CHEAPER, verdict(original, plan("1", new ColumnInfo("ID", "int4", Types.INTEGER), NOME)));
    }

    @Test
    void seLeColonneNonSiSannoLoSiDice() {
        Plan unknown = new Plan(plan("1").nodes(), Optional.empty());
        Checked c = QueryVariants.compare(P, plan("100", ID), unknown);
        assertEquals(Verdict.CHEAPER, c.verdict());
        assertFalse(c.detail().isBlank());
        assertTrue(QueryVariants.compare(P, plan("100", ID), plan("1", ID)).detail().isBlank());
    }

    @Test
    void inTestaLaPiuEconomicaInFondoLeCostoseELeRifiutate() {
        Plan original = plan("100", ID);
        Checked rejected = Checked.without(P, Verdict.REJECTED, "errore");
        Checked costlier = QueryVariants.compare(P, original, plan("200", ID));
        Checked cheap = QueryVariants.compare(P, original, plan("50", ID));
        Checked cheapest = QueryVariants.compare(P, original, plan("2", ID));
        Checked other = QueryVariants.compare(P, original, plan("1", NOME));
        assertEquals(List.of(cheapest, cheap, costlier, other, rejected),
                QueryVariants.sorted(List.of(rejected, costlier, other, cheap, cheapest)));
    }

    @Test
    void unIndiceSiRiconosceAncheConUnCommentoDavanti() {
        assertTrue(QueryVariants.isIndex("-- motivo\ncreate unique index i on t (a)"));
        assertTrue(QueryVariants.isIndex("/* x */ CREATE INDEX CONCURRENTLY i ON t (a);"));
        assertTrue(QueryVariants.isIndex("CREATE BITMAP INDEX i ON t (a)"));
        assertFalse(QueryVariants.isIndex("SELECT 'CREATE INDEX i'"));
        assertFalse(QueryVariants.isIndex("CREATE TABLE index_t (a int)"));
    }
}
