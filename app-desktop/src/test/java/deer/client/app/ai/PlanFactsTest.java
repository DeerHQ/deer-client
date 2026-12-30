package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.local.LocalModel;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryFacts;
import deer.client.db.advisor.TableFacts;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlanFactsTest {
    private static final PlanStep SCAN = new PlanStep(PlanStep.Kind.FULL_SCAN, "Seq Scan", "vendite", "ordini", "o",
            "", "(stato =\n  'APERTO')", List.of(), "", List.of(), List.of(), 12.5, 40, -1, 1, -1, -1, false, -1,
            List.of());

    @Test
    void ilPianoTieneAlberoCostiEFiltri() {
        PlanStep sort = PlanStep.of(PlanStep.Kind.SORT, "Sort", 20, 40, List.of(SCAN));
        assertEquals("""
                Sort (cost=20, estimated rows=40)
                  Seq Scan on vendite.ordini as o (cost=12.50, estimated rows=40) filter: (stato = 'APERTO')""",
                PlanFacts.plan(sort));
    }

    @Test
    void iValoriDeiParametriNonVannoAllAssistente() {
        PlanStep scan = new PlanStep(PlanStep.Kind.FULL_SCAN, "Seq Scan", "", "t1", "t1", "", "((cf = 'RSS''M'::text) "
                + "AND (n > 12.5) AND (col2 = 7))", List.of(), "", List.of(), List.of(), 1, 1, -1, 1, -1, -1, false, -1,
                List.of());
        assertTrue(PlanFacts.planWithoutValues(scan).endsWith("filter: ((cf = ?::text) AND (n > ?) AND (col2 = ?))"),
                PlanFacts.planWithoutValues(scan));
        var pg = deer.client.sql.SqlFlavor.POSTGRESQL;
        assertEquals("invalid input syntax for type integer: \"?\" in t1", PlanFacts.withoutValues(
                "invalid input syntax for type integer: \"segreto\" in t1", "SELECT * FROM t1 WHERE a = :a",
                "SELECT * FROM t1 WHERE a = 'segreto'", pg));
        assertEquals("bad value \"?\" in WHERE n = ?", PlanFacts.withoutValues(
                "bad value \"Mario Rossi\" in WHERE n = 'O''Brien'", "SELECT :a, :b, :c",
                "SELECT 'Mario', 'Mario Rossi', 'O''Brien'", pg));
        assertEquals("manca x", PlanFacts.withoutValues("manca x", "SELECT x", "SELECT x", pg));
    }

    @Test
    void unPianoLunghissimoSiTroncaELoDice() {
        PlanStep big = PlanStep.of(PlanStep.Kind.OTHER, "Append", 1, 1,
                java.util.Collections.nCopies(PlanFacts.MAX_STEPS + 5, SCAN));
        String text = PlanFacts.plan(big);
        assertTrue(text.endsWith("[… truncated]"));
        assertEquals(PlanFacts.MAX_STEPS + 1, text.lines().count());
    }

    @Test
    void unPianoAlLimiteNonSiDiceTroncato() {
        PlanStep big = PlanStep.of(PlanStep.Kind.OTHER, "Append", 1, 1,
                java.util.Collections.nCopies(PlanFacts.MAX_STEPS - 1, SCAN));
        assertFalse(PlanFacts.plan(big).contains("truncated"));
    }

    @Test
    void leTabelleHannoRigheEIndici() {
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "vendite", null, null, "", false);
        MetaNode note = new MetaNode(MetaKind.TABLE, "note", null, null, null, null, "", false);
        Map<String, TableFacts> tables = new java.util.LinkedHashMap<>();
        tables.put("a", new TableFacts(ordini, 5000, List.of("id"),
                List.of(new IndexDef("pk_ordini", true, List.of("id")),
                        new IndexDef("i_due", false, List.of("stato", "data")))));
        tables.put("b", new TableFacts(note, -1, List.of("id"), List.of()));
        assertEquals("""
                vendite.ordini: about 5000 rows
                  UNIQUE INDEX pk_ordini (id)
                  INDEX i_due (stato, data)
                note: row count unknown
                  no indexes""", PlanFacts.tables(new QueryFacts(SCAN, tables)));
    }

    @Test
    void ilModelloSulComputerConosceSoloISuoiDialetti() {
        assertTrue(LocalModel.DEER_AI_SQL_1.knows("PostgreSQL"));
        assertFalse(LocalModel.DEER_AI_SQL_1.knows("Oracle Database"));
        assertFalse(LocalModel.DEER_AI_SQL_1.knows("DuckDB"));
    }
}
