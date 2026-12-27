package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le fasi che la sessione scrive nel registro delle prestazioni. */
class FasiEsecuzioneTest {
    private static final List<Phase> ESECUZIONE = List.of(Phase.INPUT, Phase.QUEUED, Phase.DEQUEUED,
            Phase.CONNECTED, Phase.CURSOR_CLOSED, Phase.SENT, Phase.EXECUTED, Phase.RESULT_METADATA,
            Phase.FIRST_ROW, Phase.PAGE_READ, Phase.CONVERSION);

    @TempDir
    Path dir;

    private DatabaseSession session;

    @BeforeEach
    void apri() throws Exception {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        ConnectionProfile profile = new ConnectionProfile("t", "prova", "sqlite", "", 0,
                dir.resolve("fasi.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        session = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        session.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
        for (int i = 0; i < 10; i++) {
            session.execute("INSERT INTO t (nome) VALUES ('n" + i + "')", ExecutionOptions.DEFAULT).join();
        }
    }

    @AfterEach
    void chiudi() {
        session.close();
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        PerfTrace.reset();
    }

    @Test
    void con_il_registro_spento_le_opzioni_non_si_copiano() {
        // Spento l'id è 0: withTrace(0) non deve allocare una copia a ogni esecuzione.
        assertSame(ExecutionOptions.DEFAULT, ExecutionOptions.DEFAULT.withTrace(0));
        assertEquals(7, ExecutionOptions.DEFAULT.withTrace(7).trace());
    }

    private static PerfTrace.Execution execution(long id) {
        return PerfTrace.recent(Duration.ofMinutes(1)).stream().filter(e -> e.id() == id).findFirst()
                .orElseThrow();
    }

    @Test
    void una_query_scrive_tutte_le_fasi_del_motore_in_ordine() {
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        var rows = (ExecutionResult.Rows) session.execute("SELECT id, nome FROM t ORDER BY id",
                new ExecutionOptions(5, 5, false).withTrace(id)).join();
        assertEquals(5, rows.rows().size());
        assertEquals(ESECUZIONE, execution(id).phases());
    }

    @Test
    void una_pagina_successiva_ha_coda_prima_riga_e_conversione() {
        session.execute("SELECT id, nome FROM t ORDER BY id", new ExecutionOptions(4, 4, false)).join();
        long id = PerfTrace.begin(PerfTrace.Source.FETCH);
        assertEquals(4, session.fetchMore(4, id).join().rows().size());
        assertEquals(List.of(Phase.INPUT, Phase.QUEUED, Phase.DEQUEUED, Phase.FIRST_ROW, Phase.PAGE_READ,
                Phase.CONVERSION), execution(id).phases());
    }

    @Test
    void senza_identificativo_la_sessione_non_scrive_nulla() {
        session.execute("SELECT id, nome FROM t ORDER BY id", ExecutionOptions.DEFAULT).join();
        assertTrue(PerfTrace.recent(Duration.ofMinutes(1)).isEmpty());
    }

    @Test
    void un_istruzione_annullata_finisce_con_la_fase_fallita() throws Exception {
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        var running = session.execute("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c"
                + " WHERE x < 2000000000) SELECT count(*) FROM c", ExecutionOptions.DEFAULT.withTrace(id));
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!execution(id).has(Phase.SENT) && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        Thread.sleep(50);
        session.cancel();
        assertThrows(CompletionException.class, running::join);
        List<Phase> phases = execution(id).phases();
        assertEquals(List.of(Phase.INPUT, Phase.QUEUED, Phase.DEQUEUED, Phase.CONNECTED, Phase.CURSOR_CLOSED,
                Phase.SENT), phases.subList(0, 6));
        assertEquals(Phase.FAILED, phases.getLast());
    }
}
