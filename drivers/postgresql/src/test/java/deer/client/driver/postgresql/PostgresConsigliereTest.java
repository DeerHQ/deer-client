package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.advisor.PlanPredicate;
import deer.client.db.advisor.PlanSortKey;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryAdvice;
import deer.client.db.advisor.QueryAdvisor;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.TableFacts;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Il consigliere sui piani veri di PostgreSQL 16, salvati in
 * {@code src/test/resources/…/piani}: come si leggono e che cosa se ne
 * conclude, senza server. Le tabelle sono {@code prova.mov} (200 000 righe)
 * e {@code prova.cli} (3 000 righe).
 */
class PostgresConsigliereTest {
    private final PostgresPlugin plugin = new PostgresPlugin();
    private final QueryPlans plans = plugin.admin().queryPlans().orElseThrow();

    private static PlanStep plan(String name) throws Exception {
        try (InputStream in = PostgresConsigliereTest.class.getResourceAsStream("piani/" + name + ".json")) {
            return PostgresPlanReader.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static TableFacts table(String name, long rows, List<String> columns, IndexDef... indexes) {
        return new TableFacts(new MetaNode(MetaKind.TABLE, name, null, "prova", null, null, "", false), rows,
                columns, List.of(indexes));
    }

    private static Map<String, TableFacts> facts(IndexDef... movIndexes) {
        Map<String, TableFacts> out = new HashMap<>();
        out.put(QueryAdvisor.key("prova", "mov"), table("mov", 200_000,
                List.of("id", "cliente_id", "stato", "creato", "nota", "gruppo", "sottogruppo"), movIndexes));
        out.put(QueryAdvisor.key("prova", "cli"), table("cli", 3_000, List.of("id", "nome")));
        return out;
    }

    private List<QueryAdvice> advise(String name, IndexDef... movIndexes) throws Exception {
        return QueryAdvisor.analyze(plugin, plan(name), facts(movIndexes), plans);
    }

    @Test
    void leCondizioniSiRiduconoAColonnaETipoDiConfronto() {
        assertEquals(List.of(new PlanPredicate("mov", "creato", PlanPredicate.Kind.RANGE),
                new PlanPredicate("mov", "cliente_id", PlanPredicate.Kind.EQUALITY),
                new PlanPredicate("mov", "stato", PlanPredicate.Kind.EQUALITY)),
                PostgresPlanReader.predicates("((mov.creato > '2024-06-01'::date) AND (mov.cliente_id = 42) "
                        + "AND ((mov.stato)::text = 'aperto'::text))"));
        // Un join vale per le colonne di tutte e due le tabelle.
        assertEquals(List.of(new PlanPredicate("m", "cliente_id", PlanPredicate.Kind.EQUALITY),
                new PlanPredicate("c", "id", PlanPredicate.Kind.EQUALITY)),
                PostgresPlanReader.predicates("(m.cliente_id = c.id)"));
        assertEquals(List.of(new PlanPredicate("t", "Colonna \"strana\"", PlanPredicate.Kind.EQUALITY)),
                PostgresPlanReader.predicates("(t.\"Colonna \"\"strana\"\"\" = ANY ('{1,2}'::integer[]))"));
        assertEquals(List.of(new PlanPredicate("t", "nome", PlanPredicate.Kind.EQUALITY)),
                PostgresPlanReader.predicates("((t.nome)::text = 'a AND b'::text)"));
        // Funzioni, OR, sottoquery e negazioni non danno una colonna da indicizzare.
        for (String other : List.of("(lower(t.nome) = 'x'::text)", "((t.a = 1) OR (t.b = 2))",
                "(NOT (hashed SubPlan 1))", "(t.a IS NULL)", "(t.a <> 3)", "((t.a + 1) = 3)",
                "(t.nome ~~ '%x'::text)")) {
            assertEquals(List.of(PlanPredicate.other()), PostgresPlanReader.predicates(other), other);
        }
        assertEquals(List.of(), PostgresPlanReader.predicates(""));
    }

    @Test
    void leChiaviDiOrdinamentoSonoColonneSoloSeSemplici() {
        assertEquals(new PlanSortKey("m", "creato", true), PostgresPlanReader.sortKey("m.creato DESC"));
        assertEquals(new PlanSortKey("m", "id", false), PostgresPlanReader.sortKey("m.id"));
        assertEquals("", PostgresPlanReader.sortKey("m.id NULLS FIRST").column());
        assertEquals("", PostgresPlanReader.sortKey("(lower(m.nota))").column());
    }

    @Test
    void unaTabellaGrandeLettaTuttaPerPocheRigheChiedeUnIndiceSulFiltro() throws Exception {
        PlanStep plan = plan("lettura-completa");
        assertEquals(PlanStep.Kind.FULL_SCAN, plan.kind());
        assertEquals("prova", plan.schema());
        assertEquals("mov", plan.table());
        assertFalse(plan.measured());

        List<QueryAdvice> advice = advise("lettura-completa");
        assertEquals(1, advice.size());
        QueryAdvice a = advice.getFirst();
        assertEquals(QueryAdvice.Kind.FULL_SCAN, a.kind());
        assertEquals(200_000, a.rowsIn());
        assertEquals(1, a.rowsOut());
        // Prima le uguaglianze, nell'ordine del filtro, poi l'intervallo.
        assertEquals(List.of("cliente_id", "stato", "creato"), a.columns());
        assertTrue(a.createsIndex());
        assertEquals("CREATE INDEX \"mov_cliente_id_stato_creato_idx\" ON \"prova\".\"mov\" "
                + "(\"cliente_id\", \"stato\", \"creato\");", a.script());
    }

    @Test
    void seLIndiceCEGiaNonSeNeProponeUnAltro() throws Exception {
        QueryAdvice a = advise("lettura-completa",
                new IndexDef("mov_esistente", false, List.of("cliente_id", "stato", "creato", "id"))).getFirst();
        assertEquals("mov_esistente", a.existingIndex());
        assertEquals("", a.script());
        assertFalse(a.createsIndex());
        // Un indice che comincia con un'altra colonna non conta.
        assertTrue(advise("lettura-completa", new IndexDef("altro", false, List.of("stato", "cliente_id")))
                .getFirst().createsIndex());
    }

    @Test
    void unaTabellaPiccolaOUnFiltroCheTieneQuasiTuttoNonSiSegnalano() throws Exception {
        Map<String, TableFacts> small = facts();
        small.put(QueryAdvisor.key("prova", "mov"), table("mov", 500, List.of("cliente_id", "stato", "creato")));
        assertEquals(List.of(), QueryAdvisor.analyze(plugin, plan("lettura-completa"), small, plans));
        // Nell'ordinamento il filtro tiene 50 000 righe su 200 000: l'indice sul filtro non aiuterebbe.
        assertTrue(advise("ordinamento-su-disco").stream().noneMatch(a -> a.kind() == QueryAdvice.Kind.FULL_SCAN));
    }

    @Test
    void unOrdinamentoFinitoSuDiscoProponeUnIndiceSulleChiavi() throws Exception {
        PlanStep plan = plan("ordinamento-su-disco");
        assertTrue(plan.diskSort());
        assertTrue(plan.sortKilobytes() > 0);
        List<QueryAdvice> advice = advise("ordinamento-su-disco");
        assertEquals(1, advice.size());
        QueryAdvice a = advice.getFirst();
        assertEquals(QueryAdvice.Kind.DISK_SORT, a.kind());
        assertEquals(50_000, a.rowsIn());
        assertEquals(plan.sortKilobytes(), a.rowsOut());
        assertEquals(List.of("creato", "id"), a.columns());
        assertTrue(a.script().startsWith("CREATE INDEX \"mov_creato_id_idx\" ON \"prova\".\"mov\""), a.script());
    }

    @Test
    void unJoinAnnidatoCheRileggeLaTabellaProponeUnIndiceSullaColonnaDelJoin() throws Exception {
        List<QueryAdvice> advice = advise("join-annidato");
        assertEquals(1, advice.size(), advice.toString());
        QueryAdvice a = advice.getFirst();
        assertEquals(QueryAdvice.Kind.NESTED_LOOP, a.kind());
        assertEquals("mov", a.table().name());
        assertEquals(399, a.rowsIn());
        assertEquals(200_000, a.rowsOut());
        assertEquals(List.of("cliente_id"), a.columns());
        assertTrue(a.createsIndex());
    }

    @Test
    void conLeRigheMesseDaParteContanoQuelleENonLaTabella() throws Exception {
        List<QueryAdvice> advice = advise("join-annidato-con-righe-messe-da-parte");
        assertEquals(1, advice.size(), advice.toString());
        QueryAdvice a = advice.getFirst();
        assertEquals(QueryAdvice.Kind.NESTED_LOOP, a.kind());
        assertEquals(3_000, a.rowsIn());
        assertEquals(286, a.rowsOut());
        // La colonna del join, poi quella del filtro: tutte e due per uguaglianza.
        assertEquals(List.of("cliente_id", "creato"), a.columns());
    }

    @Test
    void unaStimaMoltoLontanaDalVeroChiedeDiAggiornareLeStatistiche() throws Exception {
        List<QueryAdvice> advice = advise("stima-sbagliata");
        assertEquals(List.of(QueryAdvice.Kind.FULL_SCAN, QueryAdvice.Kind.WRONG_ESTIMATE),
                advice.stream().map(QueryAdvice::kind).sorted().toList());
        QueryAdvice wrong = advice.stream().filter(a -> a.kind() == QueryAdvice.Kind.WRONG_ESTIMATE).findFirst()
                .orElseThrow();
        assertEquals(21, wrong.rowsIn());
        assertEquals(2_000, wrong.rowsOut());
        assertEquals("ANALYZE \"prova\".\"mov\";", wrong.script());
        assertFalse(wrong.createsIndex());
        QueryAdvice scan = advice.stream().filter(a -> a.kind() == QueryAdvice.Kind.FULL_SCAN).findFirst()
                .orElseThrow();
        assertEquals(List.of("gruppo", "sottogruppo"), scan.columns());
    }

    @Test
    void diUnaTabellaSconosciutaSiDiceIlProblemaSenzaProporreNulla() throws Exception {
        List<QueryAdvice> advice = QueryAdvisor.analyze(plugin, plan("stima-sbagliata"), Map.of(), plans);
        // Senza le righe della tabella la lettura completa si riconosce dalle righe scartate.
        QueryAdvice scan = advice.stream().filter(a -> a.kind() == QueryAdvice.Kind.FULL_SCAN).findFirst()
                .orElseThrow();
        assertNull(scan.table());
        assertEquals(200_000, scan.rowsIn());
        assertEquals("", scan.script());
    }

    @Test
    void iSegnapostoSiRiconosconoFuoriDaiTesti() {
        assertTrue(PostgresPlans.hasPlaceholders("SELECT * FROM t WHERE a = $1 AND b = $2"));
        assertFalse(PostgresPlans.hasPlaceholders("SELECT '$1', $tag$ $2 $tag$ FROM t -- $3"));
    }
}
