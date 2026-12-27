package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.engine.ConnectionCounter;
import deer.client.engine.DataCompare;
import deer.client.engine.DataSearch;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionEstimates;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.SideConnectionProbe;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La connessione laterale sul motore vero: le operazioni
 * interattive ripetute non aprono connessioni nuove, la laterale non vede ciò
 * che l'editor non ha confermato, e parla con lo stesso server e lo stesso
 * utente dell'editor. Le righe {@code MISURA laterale} danno il tempo della
 * prima ricerca nei dati, che apre la connessione, e di quelle ripetute.
 */
@Tag(LiveEngine.TAG)
class LiveSideConnectionTest {
    private static final String TABLE = "laterale_prove";

    private static String label(LiveEngine engine) {
        return System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id());
    }

    private static void create(LiveEngine engine, DatabaseSession s) {
        LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
        s.execute(engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY, \"testo\" VARCHAR(50))"),
                ExecutionOptions.DEFAULT.confirm()).join();
        if (!s.isAutoCommit()) {
            s.commit().join();
        }
    }

    private static long count(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM \"" + TABLE + "\"")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /**
     * Le righe che la laterale conta mentre l'editor ne ha una non confermata.
     * Dove chi legge aspetta chi scrive, la lettura rinuncia dopo due secondi:
     * anche così la riga non si è vista, e conta zero.
     */
    private static long countWhileUncommitted(LiveEngine engine, Connection c) throws SQLException {
        String limit = engine.lockTimeout(2000);
        if (limit == null) {
            return count(c);
        }
        try (Statement st = c.createStatement()) {
            st.execute(limit);
            try {
                return count(c);
            } catch (SQLException e) {
                if (!engine.isLockTimeout(e)) {
                    throw e;
                }
                return 0;
            } finally {
                // La laterale resta aperta per le letture dopo: torna com'era.
                st.execute(engine.lockTimeout(0));
            }
        }
    }

    private static int search(LiveEngine engine, DatabaseSession s, String text) {
        return new DataSearch(s).run(engine.catalog(), engine.schema(), text, 10, hit -> {}).join().stream()
                .filter(h -> h.table().name().equalsIgnoreCase(TABLE)).mapToInt(h -> (int) h.rows()).sum();
    }

    @Test
    void leOperazioniRipetuteNonApronoConnessioniNuove() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            create(engine, s);
            s.execute("INSERT INTO \"" + TABLE + "\" VALUES (1, 'alfa')", ExecutionOptions.DEFAULT.confirm()).join();
            String id = s.profile().id();
            String select = "SELECT \"id\", \"testo\" FROM \"" + TABLE + "\" ORDER BY \"id\"";
            DataCompare.Source source = new DataCompare.Source(s, select);

            ConnectionCounter.Counts start = ConnectionCounter.of(id);
            long t0 = System.nanoTime();
            assertEquals(1, search(engine, s, "alfa"));
            double firstMs = (System.nanoTime() - t0) / 1e6;
            ExecutionEstimates.tableRows(s, engine.node(MetaKind.TABLE, TABLE)).join();
            ExecutionEstimates.affectedRows(s, "DELETE FROM \"" + TABLE + "\" WHERE \"id\" = 1").join();
            new DataCompare().run(source, source, List.of("id")).join();
            ConnectionCounter.Counts first = ConnectionCounter.of(id).minus(start);
            assertEquals(2, first.side(), "ricerca e stime sulla stessa, il confronto ne usa due insieme: " + first);
            assertEquals(2, first.total(), first.toString());

            ConnectionCounter.Counts before = ConnectionCounter.of(id);
            int rounds = 10;
            double[] ms = new double[rounds];
            for (int i = 0; i < rounds; i++) {
                s.execute(select, ExecutionOptions.DEFAULT).join();
                long t = System.nanoTime();
                assertEquals(1, search(engine, s, "alfa"));
                ms[i] = (System.nanoTime() - t) / 1e6;
                ExecutionEstimates.affectedRows(s, "DELETE FROM \"" + TABLE + "\" WHERE \"id\" = 1").join();
                new DataCompare().run(source, source, List.of("id")).join();
            }
            ConnectionCounter.Counts repeated = ConnectionCounter.of(id).minus(before);
            Arrays.sort(ms);
            System.out.println(String.format(Locale.ROOT, "MISURA laterale motore=%s prima-ricerca-ms=%.1f "
                    + "ricerca-ripetuta-mediana-ms=%.1f giri=%d connessioni-prima-sequenza=%d "
                    + "connessioni-nuove-nelle-ripetizioni=%d aperte-adesso=%d", label(engine), firstMs,
                    (ms[rounds / 2 - 1] + ms[rounds / 2]) / 2, rounds, first.total(), repeated.total(),
                    SideConnectionProbe.sideConnectionsOpen(s)));
            assertEquals(0, repeated.total(), "connessioni nuove nelle ripetizioni: " + repeated);
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
        }
    }

    @Test
    void suSqlServerLaRicercaSaltaLaTabellaBloccataEProsegue() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"));
        try (DatabaseSession s = engine.open(engine.profile(false))) {
            create(engine, s);
            LiveEngine.attempt(s, "DROP TABLE laterale_visibile");
            s.execute("CREATE TABLE laterale_visibile (testo VARCHAR(50))", ExecutionOptions.DEFAULT.confirm()).join();
            s.execute("INSERT INTO laterale_visibile VALUES ('ricerca_lenta')", ExecutionOptions.DEFAULT.confirm()).join();
            s.commit().join();
            s.execute("INSERT INTO \"" + TABLE + "\" VALUES (7, 'ricerca_lenta')", ExecutionOptions.DEFAULT.confirm())
                    .join();
            assertTrue(s.hasOpenTransaction());
            DataSearch job = new DataSearch(s);
            try {
                var hits = job.run(engine.catalog(), engine.schema(), "ricerca_lenta", 10, hit -> {})
                        .get(15, TimeUnit.SECONDS);
                var blocked = hits.stream().filter(h -> TABLE.equalsIgnoreCase(h.table().name())).findFirst()
                        .orElseThrow();
                assertEquals(0, blocked.rows());
                assertFalse(blocked.error().isBlank(), "la tabella saltata va segnalata");
                assertTrue(hits.stream().anyMatch(h -> "laterale_visibile".equalsIgnoreCase(h.table().name())
                        && h.rows() == 1 && h.error().isEmpty()));
                assertTrue(s.hasOpenTransaction());
                assertEquals(1L, (long) SideConnectionProbe.onEditor(s, LiveSideConnectionTest::count));
                s.commit().join();
            } finally {
                job.cancel();
                if (s.hasOpenTransaction()) {
                    s.rollback().join();
                }
            }
            assertEquals(1, search(engine, s, "ricerca_lenta"), "la tabella torna leggibile dopo il commit");
            LiveEngine.attempt(s, "DROP TABLE laterale_visibile");
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
        }
    }

    @Test
    void laLateraleNonVedeLaTransazioneNonConfermataDellEditor() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.hasManualCommit() && !engine.id().equals("trino"),
                engine.id() + " non ha transazioni da tenere aperte");
        try (DatabaseSession s = engine.open(engine.profile(false))) {
            create(engine, s);
            s.execute("INSERT INTO \"" + TABLE + "\" VALUES (7, 'nonconfermata')", ExecutionOptions.DEFAULT.confirm())
                    .join();
            assertTrue(s.hasOpenTransaction(), "la transazione dell'editor è aperta");
            assertEquals(1L, (long) SideConnectionProbe.onEditor(s, LiveSideConnectionTest::count),
                    "l'editor vede la sua riga");
            assertEquals(0L, (long) SideConnectionProbe.onSide(s, c -> countWhileUncommitted(engine, c)),
                    "la laterale non vede la riga non confermata");
            if (engine.lockTimeout(0) == null) {
                // Il caso con blocchi su SQL Server ha una prova dedicata. CockroachDB può ancora attendere.
                assertEquals(0, search(engine, s, "nonconfermata"), "nemmeno la ricerca nei dati");
            }
            assertTrue(s.hasOpenTransaction(), "la laterale non tocca la transazione dell'editor");
            s.commit().join();
            assertEquals(1L, (long) SideConnectionProbe.onSide(s, LiveSideConnectionTest::count),
                    "dopo il commit la vede");
            assertEquals(1, search(engine, s, "nonconfermata"));
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
        }
    }

    @Test
    void laLateraleParlaConLoStessoServerDellEditor() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            String editorUrl = SideConnectionProbe.onEditor(s, c -> c.getMetaData().getURL());
            String editorUser = SideConnectionProbe.onEditor(s, c -> c.getMetaData().getUserName());
            String editorCatalog = SideConnectionProbe.onEditor(s, Connection::getCatalog);
            assertEquals(editorUrl, SideConnectionProbe.onSide(s, c -> c.getMetaData().getURL()));
            assertEquals(editorUser, SideConnectionProbe.onSide(s, c -> c.getMetaData().getUserName()));
            assertEquals(editorCatalog, SideConnectionProbe.onSide(s, Connection::getCatalog));
            if (engine.networked()) {
                assertTrue(editorUrl.contains(String.valueOf(engine.port())), "l'indirizzo del motore in prova");
            }
        }
    }
}
