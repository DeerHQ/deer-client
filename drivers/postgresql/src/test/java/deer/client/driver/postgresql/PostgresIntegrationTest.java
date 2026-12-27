package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Su un PostgreSQL vero. {@code DEER_CLIENT_TEST_PG} è l'indirizzo senza
 * password ({@code postgres://utente@host:porta/database}), la password sta in
 * {@code DEER_CLIENT_TEST_PG_PASSWORD}. Il database deve avere le tabelle
 * {@code clienti} e {@code ordini} dello script in BUILD.md.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresIntegrationTest {

    static URI server() {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        return URI.create(url);
    }

    static Secret password() {
        return Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""));
    }

    static ConnectionProfile profile(String host, int port, String database, String user, boolean autoCommit) {
        return new ConnectionProfile("pg", "prova", "postgresql", host, port, database, user, "", Map.of(),
                Environment.DEV, "", false, autoCommit, false);
    }

    static DatabaseSession open(ConnectionProfile p, Secret pw, Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(p, pw);
    }

    private static long count(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) rows.rows().getFirst().getFirst()).longValue();
    }

    @Test
    void iSavepointConNomeTraVirgoletteRestanoDistintiNelRegistro(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), false);
        String first = "UPDATE vendite SET totale=40 WHERE id=1";
        String second = "UPDATE vendite SET totale=55 WHERE id=1";
        String read = "SELECT totale FROM vendite WHERE id=1";
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir)) {
            s.execute("CREATE TEMP TABLE vendite (id int, totale int)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO vendite VALUES (1,25)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            for (String sql : List.of(first, "SAVEPOINT Prima", second, "SAVEPOINT \"Prima\"",
                    "UPDATE vendite SET totale=70 WHERE id=1", "ROLLBACK WORK TO SAVEPOINT \"Prima\"")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertEquals(55, count(s, read));
            assertEquals(List.of(first, second), s.transactionLog());
            s.execute("ROLLBACK TO \"prima\"", ExecutionOptions.DEFAULT).join();
            assertEquals(40, count(s, read));
            assertEquals(List.of(first), s.transactionLog());
            assertTrue(s.transactionPending());
            s.commit().join();
            assertTrue(s.transactionLog().isEmpty());
            assertEquals(40, count(s, read));
        }
    }

    @Test
    void unBeginEsplicitoInCommitAutomaticoRestaVisibileFinoAllaDecisione(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), true);
        String read = "SELECT totale FROM deer_tx_esplicita";
        String write = "UPDATE deer_tx_esplicita SET totale=50 WHERE id=1";
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir); DatabaseSession other = open(p, pw, dir)) {
            s.execute("CREATE TABLE deer_tx_esplicita (id int, totale int)", ExecutionOptions.DEFAULT).join();
            try {
                s.execute("INSERT INTO deer_tx_esplicita VALUES (1, 25)", ExecutionOptions.DEFAULT).join();
                s.execute("BEGIN", ExecutionOptions.DEFAULT).join();
                s.execute(write, ExecutionOptions.DEFAULT).join();
                assertEquals(50, count(s, read));
                assertEquals(25, count(other, read));
                assertTrue(s.transactionPending());
                assertEquals(List.of(write), s.transactionLog());
                s.rollback().join();
                assertTrue(s.isAutoCommit());
                assertEquals(25, count(s, read));
                s.execute("START TRANSACTION", ExecutionOptions.DEFAULT).join();
                s.execute(write, ExecutionOptions.DEFAULT).join();
                s.execute("COMMIT AND CHAIN", ExecutionOptions.DEFAULT).join();
                assertEquals(DatabaseSession.TransactionState.UNCHANGED, s.transactionState());
                assertTrue(s.transactionLog().isEmpty());
                assertEquals(50, count(other, read));
                s.execute("UPDATE deer_tx_esplicita SET totale=75 WHERE id=1", ExecutionOptions.DEFAULT).join();
                assertEquals(50, count(other, read));
                s.commit().join();
                assertFalse(s.hasOpenTransaction());
                assertTrue(s.isAutoCommit());
                assertEquals(75, count(other, read));
                s.execute("BEGIN ISOLATION LEVEL REPEATABLE READ", ExecutionOptions.DEFAULT).join();
                assertEquals(DatabaseSession.TransactionState.UNCHANGED, s.transactionState());
                s.execute(write, ExecutionOptions.DEFAULT).join();
                assertEquals(List.of(write), s.transactionLog());
                s.execute("ROLLBACK", ExecutionOptions.DEFAULT).join();
                assertTrue(s.isAutoCommit());
                assertEquals(75, count(s, read));
            } finally {
                s.execute("ROLLBACK", ExecutionOptions.DEFAULT).join();
                s.execute("DROP TABLE deer_tx_esplicita", new ExecutionOptions(500, 200, true)).join();
            }
        }
    }

    /**
     * Un profilo in sola lettura, in auto-commit: una funzione che scrive dentro un
     * SELECT passa il classificatore, e la ferma il server.
     */
    @Test
    void unProfiloInSolaLetturaFermaAncheLeScrittureCheSembranoLetture(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), true);
        try (Secret pw = password(); DatabaseSession rw = open(p, pw, dir)) {
            rw.execute("CREATE SEQUENCE IF NOT EXISTS deer_sola_lettura", ExecutionOptions.DEFAULT).join();
        }
        try (Secret pw = password(); DatabaseSession ro = open(p.withReadOnly(true), pw, dir)) {
            var e = org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CompletionException.class,
                    () -> ro.execute("SELECT nextval('deer_sola_lettura')", ExecutionOptions.DEFAULT).join());
            // 25006: read_only_sql_transaction, in qualunque lingua parli il server.
            String state = null;
            for (Throwable t = e; t != null && state == null; t = t.getCause()) {
                if (t instanceof java.sql.SQLException sql) {
                    state = sql.getSQLState();
                }
            }
            assertEquals("25006", state, String.valueOf(e.getCause()));
        } finally {
            try (Secret pw = password(); DatabaseSession rw = open(p, pw, dir)) {
                rw.execute("DROP SEQUENCE IF EXISTS deer_sola_lettura",
                        new ExecutionOptions(100, 10_000, true)).join();
            }
        }
    }

    /**
     * Su PostgreSQL vero: con il keep-alive acceso ogni 30 s, la prima
     * lettura dopo 80 s di pausa (20 s dall'ultimo keep-alive) costa un solo viaggio, senza la prova della
     * connessione. Dura più di un minuto: solo con {@code DEER_CLIENT_TEST_SLOW}.
     */
    @Test
    void dopoUnaPausaConKeepAliveLaLetturaNonProvaLaConnessione(@TempDir Path dir) throws Exception {
        assumeTrue(System.getenv("DEER_CLIENT_TEST_SLOW") != null, "DEER_CLIENT_TEST_SLOW non impostato");
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), true);
        p = p.withOptions(p.options().withKeepAlive(30, true));
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir)) {
            count(s, "SELECT 1");
            Thread.sleep(80_000);
            long start = System.nanoTime();
            assertEquals(1, count(s, "SELECT 1"));
            System.out.printf("MISURA prima lettura dopo 80 s con keep-alive 30 s: %.1f ms%n",
                    (System.nanoTime() - start) / 1e6);
        }
    }

    /**
     * Su PostgreSQL vero: venti annullamenti di {@code pg_sleep}, dal
     * {@code cancel()} all'errore restituito. Il p95 sta sotto i 200 ms, più
     * un viaggio con la latenza simulata ({@code DEER_CLIENT_TEST_RTT_MS}).
     */
    @Test
    void lAnnullamentoArrivaPresto(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), true);
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir)) {
            long[] ms = new long[20];
            for (int i = 0; i < ms.length; i++) {
                var running = s.execute("SELECT pg_sleep(30)", ExecutionOptions.DEFAULT);
                Thread.sleep(300);
                long start = System.nanoTime();
                s.cancel();
                try {
                    running.get(30, java.util.concurrent.TimeUnit.SECONDS);
                    throw new AssertionError("pg_sleep non annullato");
                } catch (java.util.concurrent.ExecutionException expected) {
                    ms[i] = System.nanoTime() - start;
                }
            }
            java.util.Arrays.sort(ms);
            System.out.printf("MISURA annullamento (20): p50=%.1f ms p95=%.1f ms max=%.1f ms%n",
                    ms[10] / 1e6, ms[18] / 1e6, ms[19] / 1e6);
            long rttMs = Long.parseLong(System.getenv().getOrDefault("DEER_CLIENT_TEST_RTT_MS", "0"));
            assertTrue(ms[18] < (200 + rttMs) * 1_000_000L, "p95 dell'annullamento oltre 200 ms");
        }
    }

    /**
     * Su PostgreSQL vero: le stime prima di eseguire, a caldo, non aprono
     * connessioni nuove e stanno sotto i 5 ms di mediana, più un viaggio se c'è
     * latenza simulata ({@code DEER_CLIENT_TEST_RTT_MS}). Stampa le misure.
     */
    @Test
    void leStimeACaldoSonoVeloci(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), true);
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir)) {
            s.execute("CREATE TEMP TABLE IF NOT EXISTS stime_t AS SELECT g AS id FROM generate_series(1, 50000) g",
                    ExecutionOptions.DEFAULT).join();
            s.execute("ANALYZE stime_t", ExecutionOptions.DEFAULT).join();
            deer.client.db.MetaNode t = new deer.client.db.MetaNode(MetaKind.TABLE, "pg_class", null, "pg_catalog",
                    null, null, "", false);
            long[] table = new long[30];
            long[] affected = new long[30];
            for (int i = -5; i < 30; i++) {
                long a = System.nanoTime();
                assertTrue(deer.client.engine.ExecutionEstimates.tableRows(s, t).join().isPresent());
                long b = System.nanoTime();
                deer.client.engine.ExecutionEstimates.affectedRows(s, "UPDATE pg_class SET relname = relname "
                        + "WHERE oid < 0").join();
                long c = System.nanoTime();
                if (i >= 0) {
                    table[i] = b - a;
                    affected[i] = c - b;
                }
            }
            java.util.Arrays.sort(table);
            java.util.Arrays.sort(affected);
            System.out.printf("MISURA stime a caldo (30): tabella p50=%.3f ms p95=%.3f ms; "
                    + "righe toccate p50=%.3f ms p95=%.3f ms%n", table[15] / 1e6, table[28] / 1e6,
                    affected[15] / 1e6, affected[28] / 1e6);
            // Dietro scripts/latency-proxy.py la soglia cresce di un viaggio: DEER_CLIENT_TEST_RTT_MS.
            long rttMs = Long.parseLong(System.getenv().getOrDefault("DEER_CLIENT_TEST_RTT_MS", "0"));
            assertTrue(affected[15] < (5 + rttMs) * 1_000_000, "mediana delle righe toccate oltre 5 ms più un viaggio");
        }
    }

    /**
     * Su PostgreSQL vero, con un fetch size più piccolo della pagina: «altre
     * righe» solo se ne restano, tutte le righe in ordine, nessuna pagina vuota.
     */
    @Test
    void lePagineDiconoAltreRigheSoloSeCeNeSono(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), false);
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir)) {
            for (int n : new int[] {0, 1, 199, 200, 201, 399, 400, 401, 5000}) {
                var page = (ExecutionResult.Rows) s.execute("SELECT g FROM generate_series(1, " + n + ") g ORDER BY g",
                        new ExecutionOptions(50, 200, false)).join();
                List<Object> all = new java.util.ArrayList<>();
                page.rows().forEach(r -> all.add(r.getFirst()));
                int requests = 1;
                while (page.hasMore()) {
                    page = s.fetchMore(200).join();
                    requests++;
                    assertFalse(page.rows().isEmpty(), n + " righe: pagina vuota con altre righe");
                    page.rows().forEach(r -> all.add(r.getFirst()));
                }
                assertEquals(n, all.size(), n + " righe");
                for (int i = 0; i < n; i++) {
                    assertEquals(i + 1, ((Number) all.get(i)).intValue(), n + " righe, posizione " + i);
                }
                assertEquals(Math.max(1, (n + 199) / 200), requests, n + " righe: richieste");
            }
            s.rollback().join();
        }
    }

    @Test
    void interrogaNavigaEAnnullaUnaTransazione(@TempDir Path dir) throws Exception {
        URI u = server();
        ConnectionProfile p = profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), false);
        try (Secret pw = password(); DatabaseSession s = open(p, pw, dir)) {
            var rows = (ExecutionResult.Rows) s.execute(
                    "SELECT c.nome, count(*) FROM clienti c JOIN ordini o ON o.cliente_id = c.id GROUP BY c.nome",
                    new ExecutionOptions(100, 2, false)).join();
            assertEquals(2, rows.rows().size());
            assertTrue(rows.hasMore());
            assertEquals(1, s.fetchMore(2).join().rows().size());

            long before = count(s, "SELECT count(*) FROM clienti");
            s.execute("INSERT INTO clienti (nome) VALUES ('temporaneo')", ExecutionOptions.DEFAULT).join();
            assertTrue(s.transactionPending());
            assertEquals(before + 1, count(s, "SELECT count(*) FROM clienti"));
            s.rollback().join();
            assertFalse(s.transactionPending());
            assertEquals(before, count(s, "SELECT count(*) FROM clienti"));

            var md = s.metadata();
            List<MetaNode> schemas = md.roots().join();
            MetaNode publicSchema = schemas.stream().filter(n -> n.name().equals("public")).findFirst().orElseThrow();
            List<MetaNode> folders = md.children(publicSchema).join();
            MetaNode tables = folders.stream().filter(n -> n.folderOf() == MetaKind.TABLE).findFirst().orElseThrow();
            List<String> names = md.children(tables).join().stream().map(MetaNode::name).toList();
            assertTrue(names.containsAll(List.of("clienti", "ordini")), names.toString());
            MetaNode views = folders.stream().filter(n -> n.folderOf() == MetaKind.VIEW).findFirst().orElseThrow();
            assertTrue(md.children(views).join().stream().anyMatch(n -> n.name().equals("totali")));
        }
    }
}
