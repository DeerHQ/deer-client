package deer.client.core.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PerfTraceTest {
    @AfterEach
    void spegni() {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        PerfTrace.reset();
    }

    @Test
    void spento_begin_restituisce_zero_e_mark_non_registra_nulla() {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        PerfTrace.reset();
        assertEquals(0, PerfTrace.begin(PerfTrace.Source.EDITOR));
        PerfTrace.mark(42, Phase.SENT);
        PerfTrace.mark(0, Phase.SENT);
        assertTrue(PerfTrace.recent(Duration.ofMinutes(1)).isEmpty());
    }

    @Test
    void id_zero_non_registra_nulla_anche_acceso() {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        PerfTrace.mark(0, Phase.SENT);
        assertTrue(PerfTrace.recent(Duration.ofMinutes(1)).isEmpty());
    }

    @Test
    void le_fasi_di_un_esecuzione_restano_in_ordine_con_lo_stesso_id() {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        long a = PerfTrace.begin(PerfTrace.Source.EDITOR);
        long b = PerfTrace.begin(PerfTrace.Source.DATA);
        PerfTrace.mark(a, Phase.SPLIT);
        PerfTrace.mark(b, Phase.QUEUED);
        PerfTrace.mark(a, Phase.SENT);
        PerfTrace.mark(a, Phase.CONVERSION, 1_500);
        List<PerfTrace.Execution> recent = PerfTrace.recent(Duration.ofMinutes(1));
        assertEquals(2, recent.size());
        PerfTrace.Execution first = recent.stream().filter(e -> e.id() == a).findFirst().orElseThrow();
        assertEquals(List.of(Phase.INPUT, Phase.SPLIT, Phase.SENT, Phase.CONVERSION), first.phases());
        assertEquals("editor", first.source());
        assertEquals(1_500, first.steps().getLast().value());
    }

    @Test
    void il_buffer_pieno_sovrascrive_gli_eventi_piu_vecchi() {
        PhaseRing ring = new PhaseRing(8);
        for (int i = 1; i <= 20; i++) {
            ring.add(i, Phase.SENT, i, 0);
        }
        List<PhaseRing.Entry> entries = ring.snapshot();
        assertEquals(8, entries.size());
        assertEquals(13, entries.getFirst().execution());
        assertEquals(20, entries.getLast().execution());
    }

    @Test
    void scrivere_una_fase_non_alloca() {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        // Riscaldamento: il JIT compila mark prima della misura.
        for (int i = 0; i < 200_000; i++) {
            PerfTrace.mark(id, Phase.values()[i % 4 + 5]);
        }
        long before = threads.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 100_000; i++) {
            PerfTrace.mark(id, Phase.SENT);
            PerfTrace.mark(id, Phase.CONVERSION, i);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before;
        // 200.000 eventi: anche un solo oggetto per evento farebbe megabyte.
        assertTrue(allocated < 64 * 1024, "allocati " + allocated + " byte");
    }

    @Test
    void il_riepilogo_misura_ogni_fase_dalla_precedente_e_il_totale() {
        PerfTrace.Execution e = new PerfTrace.Execution(1, "editor", null, null, null, List.of(
                new PerfTrace.Execution.Step(Phase.INPUT, 0, 0),
                new PerfTrace.Execution.Step(Phase.SENT, 2_000_000, 0),
                new PerfTrace.Execution.Step(Phase.CONVERSION, 3_000_000, 500_000),
                new PerfTrace.Execution.Step(Phase.FIRST_FRAME, 10_000_000, 0)));
        List<PerfTrace.Stats> stats = PerfTrace.summary(List.of(e));
        assertEquals(2.0, find(stats, "invio").p50());
        assertEquals(0.5, find(stats, "conversione").p50());
        assertEquals(8.0, find(stats, "primo frame").p50());
        assertEquals(10.0, find(stats, "totale").p50());
    }

    @Test
    void un_esecuzione_dice_l_istante_assoluto_del_primo_evento() {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        long before = System.nanoTime();
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        long after = System.nanoTime();
        PerfTrace.mark(id, Phase.SENT);
        PerfTrace.Execution e = PerfTrace.recent(java.time.Duration.ofMinutes(1)).getLast();
        assertTrue(e.originNanos() >= before && e.originNanos() <= after, "origine fuori dall'intervallo");
        assertEquals(0, e.offset(Phase.INPUT));
        assertTrue(e.offset(Phase.SENT) >= 0);
        assertEquals(-1, e.offset(Phase.FIRST_FRAME));
    }

    @Test
    void percentili_col_rango_piu_vicino() {
        long[] v = new long[100];
        for (int i = 0; i < 100; i++) {
            v[i] = i + 1;
        }
        assertEquals(50, PerfTrace.percentile(v, 50));
        assertEquals(95, PerfTrace.percentile(v, 95));
        assertEquals(99, PerfTrace.percentile(v, 99));
        assertEquals(7, PerfTrace.percentile(new long[] {7}, 99));
    }

    @Test
    void l_esportazione_non_contiene_testo_sql_ne_valori() {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        String sql = "SELECT nome FROM clienti_segreti WHERE codice_fiscale = 'RSSMRA80A01H501U'";
        PerfTrace.describe(id, sql);
        PerfTrace.mark(id, Phase.SENT);
        String json = PerfTrace.exportJson(Duration.ofMinutes(1));
        assertFalse(json.contains("clienti_segreti"), json);
        assertFalse(json.contains("RSSMRA80A01H501U"), json);
        assertFalse(json.contains("codice_fiscale"), json);
        assertTrue(json.contains("\"firstWord\" : \"SELECT\""), json);
        assertTrue(json.contains(PerfTrace.hash(sql)), json);
        assertTrue(json.contains("\"summary\""), json);
    }

    @Test
    void la_prima_parola_e_solo_una_parola_chiave() {
        assertEquals("SELECT", PerfTrace.firstWord("  -- commento\n/* altro */ select 1"));
        assertEquals("WITH", PerfTrace.firstWord("(with x as (select 1) select * from x)"));
        assertEquals("?", PerfTrace.firstWord("@set x = 1"));
        assertEquals("?", PerfTrace.firstWord("clienti_segreti"));
        assertEquals("?", PerfTrace.firstWord(""));
    }

    @Test
    void con_jfr_ogni_fase_diventa_un_evento_della_registrazione() throws Exception {
        PerfTrace.setMode(PerfTrace.Mode.JFR);
        PerfTrace.reset();
        java.nio.file.Path file = java.nio.file.Files.createTempFile("fasi", ".jfr");
        try (jdk.jfr.Recording recording = new jdk.jfr.Recording()) {
            recording.enable("deer.client.ExecutionPhase");
            recording.start();
            long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
            PerfTrace.mark(id, Phase.SENT);
            recording.stop();
            recording.dump(file);
            List<String> phases = jdk.jfr.consumer.RecordingFile.readAllEvents(file).stream()
                    .filter(ev -> ev.getEventType().getName().equals("deer.client.ExecutionPhase"))
                    .filter(ev -> ev.getLong("execution") == id).map(ev -> ev.getString("phase")).toList();
            assertEquals(List.of("input", "invio"), phases);
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    void il_modo_si_legge_dalla_proprieta() {
        assertEquals(PerfTrace.Mode.OFF, PerfTrace.Mode.parse(null));
        assertEquals(PerfTrace.Mode.OFF, PerfTrace.Mode.parse("off"));
        assertEquals(PerfTrace.Mode.ON, PerfTrace.Mode.parse("ON"));
        assertEquals(PerfTrace.Mode.JFR, PerfTrace.Mode.parse(" jfr "));
        assertEquals(PerfTrace.Mode.OFF, PerfTrace.Mode.parse("boh"));
    }

    private static PerfTrace.Stats find(List<PerfTrace.Stats> stats, String phase) {
        return stats.stream().filter(s -> s.phase().equals(phase)).findFirst().orElseThrow();
    }
}
