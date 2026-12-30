package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.db.ServerMessage;
import deer.client.sql.SqlFlavor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La logica senza interfaccia delle funzioni dell'esecuzione: output, riepilogo, tempi, piani, protezioni. */
class EsecuzioneLogicaTest {

    @Test
    void lOutputDelServerHaOraTipoERigheSeparate() {
        ServerOutputLog log = new ServerOutputLog();
        var lines = log.add(LocalTime.of(9, 5, 1, 2_000_000), List.of(
                new ServerMessage(ServerMessage.Kind.OUTPUT, "uno\ndue"),
                new ServerMessage(ServerMessage.Kind.NOTICE, "attenzione")));
        assertEquals(3, lines.size());
        assertEquals("09:05:01.002  uno", lines.get(0).format());
        assertEquals("09:05:01.002  [NOTICE] attenzione", lines.get(2).format());
        assertTrue(log.copyText().contains("due"));
        log.clear();
        assertTrue(log.lines().isEmpty());
    }

    @Test
    void gliAvvisiDelDriverGiaRaccoltiDalServerNonSiRipetono() {
        var merged = ServerOutputLog.merge(List.of(new ServerMessage(ServerMessage.Kind.WARNING, "troncato")),
                List.of("troncato", "altro"));
        assertEquals(List.of(new ServerMessage(ServerMessage.Kind.WARNING, "troncato"),
                new ServerMessage(ServerMessage.Kind.WARNING, "altro")), merged);
    }

    @Test
    void ilRiepilogoContaStatiETempi() {
        ScriptSummary s = new ScriptSummary();
        s.add("SELECT 1", 0, 8, ScriptSummary.Status.OK, 5, 1, "");
        s.add("UPDATE   t\n SET a = 1", 9, 30, ScriptSummary.Status.ERROR, 7, -1, "manca t");
        s.add("SELECT 2", 31, 39, ScriptSummary.Status.SKIPPED, -1, -1, null);
        assertEquals(3, s.entries().size());
        assertEquals(1, s.count(ScriptSummary.Status.ERROR));
        assertEquals(12, s.totalMillis(), "le saltate non contano");
        assertEquals("UPDATE t SET a = 1", s.entries().get(1).label());
        assertEquals(2, s.entries().get(1).index());
        assertEquals("", s.entries().get(2).message());
    }

    @Test
    void iTempiDanMinimoMedianaP95EMassimo() {
        List<Double> ms = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            ms.add((double) i);
        }
        TimingStats t = TimingStats.of(ms, 10);
        assertEquals(1, t.min());
        assertEquals(50.5, t.median());
        assertEquals(95, t.p95());
        assertEquals(100, t.max());
        assertEquals(10, t.bins().size());
        assertEquals(100, t.bins().stream().mapToInt(TimingStats.Bin::count).sum());
        TimingStats same = TimingStats.of(List.of(4.0, 4.0, 4.0), 10);
        assertEquals(1, same.bins().size());
        assertEquals(4, same.p95());
    }

    private static PlanTree.Node node(String op, String cost, PlanTree.Node... children) {
        PlanTree.Node n = new PlanTree.Node(op, cost, "", "");
        n.children().addAll(List.of(children));
        return n;
    }

    @Test
    void ilConfrontoDeiPianiSegnaCostiOperazioniENodiNuovi() {
        var pinned = List.of(node("Hash Join", "0.00..120.00", node("Seq Scan on ordini", "0.00..80.00"),
                node("Seq Scan on clienti", "0.00..20.00")));
        var current = List.of(node("Hash Join", "0.00..60.00", node("Index Scan on ordini", "0.00..30.00"),
                node("Seq Scan on clienti", "0.00..20.00", node("Filter", "1"))));
        var rows = PlanComparison.compare(pinned, current);
        assertEquals(4, rows.size());
        assertEquals(PlanComparison.Change.LOWER, rows.get(0).change());
        assertEquals(Optional.of(-60.0), rows.get(0).delta());
        assertEquals(PlanComparison.Change.DIFFERENT, rows.get(1).change());
        assertEquals(PlanComparison.Change.SAME, rows.get(2).change());
        assertEquals(PlanComparison.Change.ADDED, rows.get(3).change());
        assertEquals(2, rows.get(3).depth());
        var back = PlanComparison.compare(current, pinned);
        assertEquals(PlanComparison.Change.REMOVED, back.get(3).change());
        assertEquals(PlanComparison.Change.HIGHER, back.get(0).change());
        assertEquals(Optional.of(35.5), PlanComparison.cost("cost=0.00..35.50"));
        assertTrue(PlanComparison.cost("").isEmpty());
        assertEquals(Optional.of(3.0), PlanComparison.cost("3   (0)"));
        assertEquals(Optional.of(12_000.0), PlanComparison.cost("12K  (1)"));
        assertEquals(Optional.of(2_000_000.0), PlanComparison.cost("2M(100)"));
    }

    /** Due piani di PostgreSQL con una sola operazione: il costo si confronta, i tempi del piano no. */
    @Test
    void ilConfrontoVedeICostiDeiPianiConUnNodoSoloENonContaITempiComeOperazioni() {
        var pinned = PlanTree.text(List.of(
                "Function Scan on generate_series  (cost=0.00..0.10 rows=10 width=4) "
                        + "(actual time=0.01..0.02 rows=10 loops=1)",
                "Planning Time: 0.020 ms", "Execution Time: 0.030 ms"));
        var current = PlanTree.text(List.of(
                "Function Scan on generate_series  (cost=0.00..100.00 rows=10000 width=4) "
                        + "(actual time=0.9..1.5 rows=10000 loops=1)",
                "Planning:", "  Buffers: shared hit=3", "Planning Time: 0.041 ms", "Execution Time: 2.120 ms"));
        var rows = PlanComparison.compare(pinned, current);
        assertEquals(PlanComparison.Change.HIGHER, rows.getFirst().change());
        assertEquals(99.9, rows.getFirst().delta().orElseThrow(), 1e-9);
        assertEquals(1, rows.stream().filter(r -> r.change() != PlanComparison.Change.SAME).count());
        assertEquals("Execution Time: 0.030 ms", rows.get(2).left().operation());
        assertEquals("Execution Time: 2.120 ms", rows.get(2).right().operation());
        assertEquals("Planning:", rows.get(3).right().operation());
    }

    @Test
    void iControlliPrimaDiEseguireDipendonoDallIstruzioneEDalleSoglie() {
        var prefs = ExecutionPreferences.defaults();
        assertEquals(RunSafety.Check.AFFECTED_ROWS, RunSafety.checkFor("UPDATE t SET a = 1", SqlFlavor.STANDARD,
                prefs));
        assertEquals(RunSafety.Check.AFFECTED_ROWS, RunSafety.checkFor("merge into t using u on (1=1) "
                + "when matched then delete", SqlFlavor.STANDARD, prefs));
        assertEquals(RunSafety.Check.TABLE_ROWS, RunSafety.checkFor("SELECT * FROM t", SqlFlavor.STANDARD, prefs));
        assertEquals(RunSafety.Check.NONE, RunSafety.checkFor("SELECT * FROM t LIMIT 5", SqlFlavor.STANDARD, prefs));
        assertEquals(RunSafety.Check.NONE, RunSafety.checkFor("INSERT INTO t VALUES (1)", SqlFlavor.STANDARD,
                prefs));
        var off = new ExecutionPreferences(0, 0, 10, 0, false);
        assertEquals(RunSafety.Check.NONE, RunSafety.checkFor("DELETE FROM t", SqlFlavor.STANDARD, off));
        assertEquals(RunSafety.Check.NONE, RunSafety.checkFor("SELECT * FROM t", SqlFlavor.STANDARD, off));
        assertEquals(2, RunSafety.tables("SELECT * FROM s.a JOIN b ON 1=1", SqlFlavor.STANDARD).size());
        assertEquals("s", RunSafety.tables("SELECT * FROM s.a", SqlFlavor.STANDARD).getFirst().schema());
    }

    @Test
    void soglieStimeERipetizioni() {
        assertTrue(RunSafety.exceeds(OptionalLong.of(11), 10));
        assertFalse(RunSafety.exceeds(OptionalLong.of(10), 10));
        assertFalse(RunSafety.exceeds(OptionalLong.empty(), 10));
        assertFalse(RunSafety.exceeds(OptionalLong.of(1_000_000), 0), "0 spegne");
        assertEquals(OptionalLong.of(7), RunSafety.largest(List.of(OptionalLong.empty(), OptionalLong.of(7),
                OptionalLong.of(3))));
        assertTrue(RunSafety.largest(List.of(OptionalLong.empty())).isEmpty());
        assertTrue(RunSafety.isLong(10_000, 10));
        assertFalse(RunSafety.isLong(9_999, 10));
        assertFalse(RunSafety.isLong(1_000_000, 0));
        assertTrue(RunSafety.repeatAllowed("SELECT 1", false));
        assertFalse(RunSafety.repeatAllowed("DELETE FROM t", false));
        assertTrue(RunSafety.repeatAllowed("DELETE FROM t", true));
    }

    @Test
    void lePreferenzeSiCorreggonoESiSalvano(@TempDir Path dir) throws Exception {
        var bad = new ExecutionPreferences(-5, -1, 0, -3, null).normalized();
        assertEquals(new ExecutionPreferences(0, 0, 1000, 0, true), bad);
        ExecutionPreferences.forget();
        assertEquals(ExecutionPreferences.defaults(), ExecutionPreferences.load(dir));
        ExecutionPreferences.save(new WriteBehind(), dir, new ExecutionPreferences(5, 6, 7, 8, false)).get();
        ExecutionPreferences.forget();
        var loaded = ExecutionPreferences.load(dir);
        assertEquals(new ExecutionPreferences(5, 6, 7, 8, false), loaded);
        assertFalse(loaded.desktop());
        ExecutionPreferences.forget();
    }

    @Test
    void lePreferenzeValgonoSubitoAncheSeIlFileEFermo(@TempDir Path dir) throws Exception {
        WriteBehind writes = new WriteBehind();
        Path file = dir.resolve("execution.json");
        var chosen = new ExecutionPreferences(5, 6, 7, 8, false);
        ExecutionPreferences.forget();
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var saved = ExecutionPreferences.save(writes, dir, chosen);
            assertFalse(saved.isDone(), "chi salva non aspetta il file");
            assertEquals(chosen, ExecutionPreferences.load(dir));
            assertFalse(Files.exists(file));
            fermo.sblocca();
            saved.get(30, TimeUnit.SECONDS);
        }
        ExecutionPreferences.forget();
        assertEquals(chosen, ExecutionPreferences.load(dir));
        ExecutionPreferences.forget();
    }
}
