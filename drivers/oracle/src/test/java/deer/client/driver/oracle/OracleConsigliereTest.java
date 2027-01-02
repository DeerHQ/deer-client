package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.advisor.PlanPredicate;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryAdvice;
import deer.client.db.advisor.QueryAdvisor;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.TableFacts;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Il consigliere sulle righe di {@code PLAN_TABLE}, senza server: come si
 * leggono le condizioni e che cosa se ne conclude. I piani veri li prova
 * {@link OracleConsigliereIntegrationTest}.
 */
class OracleConsigliereTest {
    private final OraclePlugin plugin = new OraclePlugin();
    private final QueryPlans plans = plugin.admin().queryPlans().orElseThrow();

    private static PlanPredicate eq(String alias, String column) {
        return new PlanPredicate(alias, column, PlanPredicate.Kind.EQUALITY);
    }

    private static PlanPredicate range(String alias, String column) {
        return new PlanPredicate(alias, column, PlanPredicate.Kind.RANGE);
    }

    private static OraclePlanReader.Row row(int id, int parent, String operation, String options, String table,
            String alias, double rows, String filter) {
        return new OraclePlanReader.Row(id, parent, operation, options, table == null ? null : "PROVA", table,
                alias == null ? null : "\"" + alias + "\"@\"SEL$1\"", 100 - id, rows, null, filter, null);
    }

    private static Map<String, TableFacts> facts(IndexDef... indexes) {
        return Map.of(QueryAdvisor.key("PROVA", "MOV"), table("MOV", 200_000,
                List.of("ID", "CLIENTE_ID", "STATO", "CREATO"), indexes),
                QueryAdvisor.key("PROVA", "CLI"), table("CLI", 3_000, List.of("ID", "NOME")));
    }

    private static TableFacts table(String name, long rows, List<String> columns, IndexDef... indexes) {
        return new TableFacts(new MetaNode(MetaKind.TABLE, name, null, "PROVA", null, null, "", false), rows,
                columns, List.of(indexes));
    }

    private List<QueryAdvice> advise(IndexDef[] indexes, OraclePlanReader.Row... rows) {
        return QueryAdvisor.analyze(plugin, OraclePlanReader.read(List.of(rows)), facts(indexes), plans);
    }

    private List<QueryAdvice> advise(OraclePlanReader.Row... rows) {
        return advise(new IndexDef[0], rows);
    }

    @Test
    void leCondizioniSiRiduconoAColonnaETipoDiConfronto() {
        assertEquals(List.of(eq("", "CLIENTE_ID"), eq("", "STATO"), range("", "CREATO")),
                OraclePlanReader.predicates("\"CLIENTE_ID\"=42 AND \"STATO\"='a AND \"b\" OR c' AND "
                        + "\"CREATO\">TO_DATE(' 2024-06-01 00:00:00', 'syyyy-mm-dd hh24:mi:ss')"));
        assertEquals(List.of(eq("M", "Colonna strana")),
                OraclePlanReader.predicates("\"M\".\"Colonna strana\"=:B1"));
        // BETWEEN diventa due confronti.
        assertEquals(List.of(range("M", "ID"), range("M", "ID")),
                OraclePlanReader.predicates("\"M\".\"ID\">=10 AND \"M\".\"ID\"<=20"));
        // Un join, anche esterno, vale per le colonne di tutte e due le tabelle.
        assertEquals(List.of(eq("M", "CLIENTE_ID"), eq("C", "ID")),
                OraclePlanReader.predicates("\"M\".\"CLIENTE_ID\"(+)=\"C\".\"ID\""));
        assertEquals(List.of(), OraclePlanReader.predicates(null));
    }

    @Test
    void unElencoDiValoriPerLaStessaColonnaValeComeUnUguaglianza() {
        assertEquals(List.of(eq("", "STATO")), OraclePlanReader.predicates("(\"STATO\"='A' OR \"STATO\"='B')"));
        assertEquals(List.of(eq("", "ID"), eq("", "STATO")),
                OraclePlanReader.predicates("\"ID\"=1 AND (\"STATO\"='A' OR \"STATO\"='B')"));
    }

    @Test
    void nelDubbioNonSiRicavaNessunaColonna() {
        for (String other : List.of("UPPER(\"NOME\")='X'", "TO_NUMBER(\"CODICE\")=5",
                "INTERNAL_FUNCTION(\"CREATO\")>SYSDATE@!", "\"A\"=1 OR \"B\"=2", "(\"A\"=1 OR \"A\">2)",
                "\"A\"<>3", "\"A\" IS NULL", "\"NOME\" LIKE '%x'", "\"A\"+1=3", "ROWNUM<=10", "\"A\"=\"B\"",
                "\"T\".\"A\"=\"T\".\"B\"", "\"T\".\"A\">\"T\".\"B\"+1", "LNNVL(\"A\"=1)",
                "\"A\"=ANY (SELECT 1 FROM \"X\" \"X\")", " NOT EXISTS (SELECT 0 FROM \"X\" \"X\" WHERE \"ID\"=:B1)",
                "CASE  WHEN \"A\"=1 AND \"B\"=2 THEN 1 END =1")) {
            assertEquals(List.of(PlanPredicate.other()), OraclePlanReader.predicates(other), other);
        }
        // PLAN_TABLE taglia una condizione troppo lunga: l'ultima parte può non essere quella vera.
        assertEquals(List.of(PlanPredicate.other()),
                OraclePlanReader.predicates("\"A\"=1 AND \"B\"='" + "è".repeat(2000)));
    }

    @Test
    void unTestoLungoNonEsaurisceLoStack() throws InterruptedException {
        List<List<PlanPredicate>> read = new java.util.concurrent.CopyOnWriteArrayList<>();
        // Uno stack piccolo, come può averlo il thread di un altro sistema.
        Thread small = new Thread(null, () -> {
            for (String text : List.of("x".repeat(3900), "''".repeat(1900))) {
                read.add(OraclePlanReader.predicates("\"A\"='" + text + "'"));
            }
        }, "stack-piccolo", 256 * 1024);
        small.start();
        small.join();
        List<PlanPredicate> a = List.of(new PlanPredicate("", "A", PlanPredicate.Kind.EQUALITY));
        assertEquals(List.of(a, a), read);
    }

    @Test
    void unaTabellaGrandeLettaTuttaPerPocheRigheChiedeUnIndiceSulFiltro() {
        List<QueryAdvice> advice = advise(row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, "\"CREATO\">SYSDATE@!-1 AND \"CLIENTE_ID\"=42"));
        assertEquals(1, advice.size(), advice.toString());
        QueryAdvice a = advice.getFirst();
        assertEquals(QueryAdvice.Kind.FULL_SCAN, a.kind());
        assertEquals(List.of("CLIENTE_ID", "CREATO"), a.columns());
        assertEquals("CREATE INDEX \"PROVA\".\"MOV_CLIENTE_ID_CREATO_IDX\" ON \"PROVA\".\"MOV\" (\"CLIENTE_ID\", \"CREATO\");",
                a.script());
    }

    @Test
    void conUnaFunzioneSullaColonnaSiDiceIlProblemaSenzaProporreUnIndice() {
        QueryAdvice a = advise(row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, "UPPER(\"STATO\")='X'")).getFirst();
        assertFalse(a.createsIndex());
        assertEquals("", a.script());
    }

    @Test
    void seLIndiceCEGiaNonSeNeProponeUnAltro() {
        QueryAdvice a = advise(new IndexDef[] {new IndexDef("MOV_CLI", false, List.of("CLIENTE_ID", "ID"))},
                row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, "\"CLIENTE_ID\"=42")).getFirst();
        assertEquals("MOV_CLI", a.existingIndex());
        assertFalse(a.createsIndex());
    }

    @Test
    void unJoinAnnidatoCheRileggeLaTabellaProponeUnIndiceSullaColonnaDelJoin() {
        List<QueryAdvice> advice = advise(row(0, -1, "SELECT STATEMENT", null, null, null, 900, null),
                row(1, 0, "NESTED LOOPS", null, null, null, 900, null),
                row(2, 1, "TABLE ACCESS", "FULL", "CLI", "C", 300, null),
                row(3, 1, "TABLE ACCESS", "FULL", "MOV", "M", 3, "\"M\".\"CLIENTE_ID\"=\"C\".\"ID\""));
        assertEquals(1, advice.size(), advice.toString());
        QueryAdvice a = advice.getFirst();
        assertEquals(QueryAdvice.Kind.NESTED_LOOP, a.kind());
        assertEquals("MOV", a.table().name());
        assertEquals(List.of("CLIENTE_ID"), a.columns());
    }

    @Test
    void diUnaParteDellaTabellaODellePrimeRigheNonSiPropongonoIndici() {
        String filter = "\"CLIENTE_ID\"=42";
        assertEquals(List.of(), advise(row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "PARTITION RANGE", "SINGLE", null, null, 10, null),
                row(2, 1, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, filter)));
        assertEquals(1, advise(row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "PARTITION RANGE", "ALL", null, null, 10, null),
                row(2, 1, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, filter)).size());
        assertEquals(List.of(), advise(row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "COUNT", "STOPKEY", null, null, 10, null),
                row(2, 1, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, filter)));
        // Per ordinare servono tutte le righe del filtro: la stima torna a dire quanto è selettivo.
        assertEquals(1, advise(row(0, -1, "SELECT STATEMENT", null, null, null, 10, null),
                row(1, 0, "COUNT", "STOPKEY", null, null, 10, null),
                row(2, 1, "VIEW", null, null, null, 10, null),
                row(3, 2, "SORT", "ORDER BY STOPKEY", null, null, 10, null),
                row(4, 3, "TABLE ACCESS", "FULL", "MOV", "MOV", 10, filter)).size());
    }

    @Test
    void diUnPianoAdattivoSiLeggeSoloLaStradaSceltaOggi() {
        String map = "<other_xml><info type=\"x\">y</info><display_map>"
                + "<row op=\"1\" dis=\"1\" par=\"0\" prt=\"0\" dep=\"1\" skp=\"0\"/>"
                + "<row op=\"2\" dis=\"1\" par=\"1\" prt=\"0\" dep=\"1\" skp=\"1\"/>"
                + "<row op=\"3\" dis=\"1\" par=\"1\" prt=\"0\" dep=\"1\" skp=\"1\"/>"
                + "<row op=\"4\" dis=\"2\" par=\"1\" prt=\"0\" dep=\"2\" skp=\"0\"/>"
                + "<row op=\"5\" dis=\"2\" par=\"1\" prt=\"0\" dep=\"2\" skp=\"1\"/>"
                + "<row op=\"6\" dis=\"3\" par=\"1\" prt=\"0\" dep=\"2\" skp=\"0\"/></display_map></other_xml>";
        PlanStep plan = OraclePlanReader.read(List.of(row(0, -1, "SELECT STATEMENT", null, null, null, 9, null),
                new OraclePlanReader.Row(1, 0, "HASH JOIN", null, null, null, null, 9, 9,
                        "\"M\".\"CLIENTE_ID\"=\"C\".\"ID\"", null, map),
                row(2, 1, "NESTED LOOPS", null, null, null, 9, null),
                row(3, 2, "STATISTICS COLLECTOR", null, null, null, 9, null),
                row(4, 3, "TABLE ACCESS", "FULL", "CLI", "C", 9, null),
                row(5, 2, "INDEX", "RANGE SCAN", "MOV_CLI", "M", 9, null),
                row(6, 1, "TABLE ACCESS", "FULL", "MOV", "M", 9, null)));
        PlanStep join = plan.children().getFirst();
        assertEquals(PlanStep.Kind.OTHER_JOIN, join.kind());
        assertEquals(List.of(eq("M", "CLIENTE_ID"), eq("C", "ID")), join.join());
        assertEquals(List.of("CLI", "MOV"), join.children().stream().map(PlanStep::table).toList());
        assertNull(OraclePlanReader.read(List.of()));
    }

    @Test
    void lAliasSiLeggeConESenzaVirgolette() {
        assertEquals("C", OraclePlanReader.alias("\"C\"@\"SEL$1\""));
        assertEquals("a@b", OraclePlanReader.alias("\"a@b\"@\"SEL$1\""));
        assertEquals("C", OraclePlanReader.alias("C@SEL$1"));
        assertEquals("", OraclePlanReader.alias(null));
    }

    @Test
    void nonOffreDiMisurareEAggiornaLeStatisticheConINomiEsatti() {
        org.junit.jupiter.api.Assertions.assertTrue(plans.canMeasure());
        assertTrue(plans.refreshStatisticsSql(facts().get(QueryAdvisor.key("PROVA", "MOV")).table())
                .contains("(ownname => '\"PROVA\"', tabname => '\"MOV\"')"));
    }
}
