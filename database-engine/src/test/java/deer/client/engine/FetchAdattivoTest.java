package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.FetchStrategy;
import deer.client.db.RowSink;
import deer.client.sql.SqlFlavor;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * La sessione legge come dice la strategia del plugin, le pagine successive
 * sono del risultato che le chiede e di nessun altro, e niente di tutto
 * questo cambia l'auto-commit della connessione.
 */
class FetchAdattivoTest {
    private static final AtomicInteger NAMES = new AtomicInteger();

    /** Un plugin su H2 in memoria con la strategia che il test gli dà. */
    private static final class Plugin implements DatabasePlugin {
        volatile FetchStrategy strategy = FetchStrategy.DEFAULT;

        @Override
        public String id() {
            return "prova";
        }

        @Override
        public String displayName() {
            return "Prova";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("org.h2.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:h2:mem:" + profile.database();
        }

        @Override
        public FetchStrategy fetchStrategy() {
            return strategy;
        }
    }

    private record Open(DatabaseSession session, Connection connection) implements AutoCloseable {
        @Override
        public void close() {
            session.close();
        }
    }

    /** Una sessione con la tabella {@code t} e gli id da 1 a {@code count}. */
    private static Open open(Plugin plugin, int count) throws SQLException {
        String name = "fetch" + NAMES.incrementAndGet();
        ConnectionProfile p = new ConnectionProfile("f", "prova", "prova", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
        String url = "jdbc:h2:mem:" + name;
        Connection c = DriverManager.getConnection(url, "sa", "");
        DatabaseSession s = new DatabaseSession(p, plugin, c, () -> {
            try {
                return DriverManager.getConnection(url, "sa", "");
            } catch (SQLException e) {
                throw deer.client.db.DatabaseException.of(e);
            }
        });
        s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome VARCHAR(40))", ExecutionOptions.DEFAULT).join();
        if (count > 0) {
            s.execute("INSERT INTO t SELECT x, 'n' || x FROM SYSTEM_RANGE(1, " + count + ")",
                    ExecutionOptions.DEFAULT).join();
        }
        return new Open(s, c);
    }

    private static ExecutionOptions page(int size) {
        return new ExecutionOptions(500, size, false);
    }

    private static ExecutionResult.Rows select(DatabaseSession s, int size) {
        return (ExecutionResult.Rows) s.execute("SELECT id, nome FROM t ORDER BY id", page(size)).join();
    }

    private static Throwable failure(CompletableFuture<?> future) {
        return assertThrows(CompletionException.class, future::join).getCause();
    }

    @Test
    void ilPrimoViaggioChiedeUnaPaginaPiuUnaRigaEISuccessiviCresconoFinoAlTetto() throws Exception {
        try (Open o = open(new Plugin(), 5000)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = select(s, 200);
            assertTrue(first.hasMore());
            assertTrue(first.cursor() != 0, "un risultato che continua ha il suo cursore");
            assertEquals(201, s.openFetchSize().join());
            int[] expected = {402, 804, 1608, 2000, 2000};
            for (int e : expected) {
                ExecutionResult.Rows more = s.fetchMore(first.cursor(), 200, 0).join();
                assertEquals(first.cursor(), more.cursor(), "le pagine dello stesso risultato hanno lo stesso cursore");
                assertEquals(e, s.openFetchSize().join());
            }
        }
    }

    @Test
    void conMolteColonneIViaggiNonCresconoOltreLeCelleDelTetto() throws Exception {
        try (Open o = open(new Plugin(), 2000)) {
            DatabaseSession s = o.session();
            StringBuilder sql = new StringBuilder("SELECT id");
            for (int i = 2; i <= 500; i++) {
                sql.append(", id AS c").append(i);
            }
            ExecutionResult.Rows page = (ExecutionResult.Rows) s.execute(sql + " FROM t ORDER BY id", page(200)).join();
            List<Integer> ids = new ArrayList<>();
            page.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            while (page.hasMore()) {
                assertEquals(201, s.openFetchSize().join(), "una pagina più una riga");
                page = s.fetchMore(page.cursor(), 200, 0).join();
                page.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            }
            assertEquals(java.util.stream.IntStream.rangeClosed(1, 2000).boxed().toList(), ids,
                    "tutte le righe, una volta sola");
        }
    }

    @Test
    void laSessioneUsaLaStrategiaDelPlugin() throws Exception {
        Plugin plugin = new Plugin();
        plugin.strategy = new FetchStrategy() {
            @Override
            public int initialFetchSize(int pageSize) {
                return 7;
            }

            @Override
            public int nextFetchSize(int pageSize, int previous, int max) {
                return Math.min(previous + 10, max);
            }

            @Override
            public int maxFetchSize(int pageSize, int preferred) {
                return 25;
            }
        };
        try (Open o = open(plugin, 1000)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = select(s, 50);
            assertEquals(7, s.openFetchSize().join());
            s.fetchMore(first.cursor(), 50, 0).join();
            assertEquals(17, s.openFetchSize().join());
            s.fetchMore(first.cursor(), 50, 0).join();
            assertEquals(25, s.openFetchSize().join());
            s.fetchMore(first.cursor(), 50, 0).join();
            assertEquals(25, s.openFetchSize().join());
        }
    }

    @ParameterizedTest(name = "{0} righe a pagine da {1}")
    @CsvSource({"0,200", "1,200", "199,200", "200,200", "201,200", "399,200", "400,200", "401,200", "5000,200",
            "200,1", "401,500", "500,500", "501,500", "5000,500", "12000,200"})
    void lePagineDelCursoreDannoTutteLeRigheUnaVoltaSola(int count, int size) throws Exception {
        try (Open o = open(new Plugin(), count)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = select(s, size);
            assertEquals(Math.min(count, size), first.rows().size());
            assertEquals(count > size, first.hasMore());
            assertEquals(first.hasMore(), first.cursor() != 0, "senza altre righe non resta un cursore");
            List<Integer> ids = new ArrayList<>();
            first.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            ExecutionResult.Rows last = first;
            int pages = 1;
            while (last.hasMore()) {
                last = s.fetchMore(first.cursor(), size, 0).join();
                pages++;
                assertFalse(last.rows().isEmpty(), "una pagina con «altre righe» prima non è mai vuota");
                assertTrue(last.rows().size() <= size);
                last.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            }
            assertEquals(0, last.cursor(), "l'ultima pagina non lascia un cursore");
            assertEquals(Math.max(1, (count + size - 1) / size), pages, "nessuna richiesta in più");
            List<Integer> expected = new ArrayList<>();
            for (int i = 1; i <= count; i++) {
                expected.add(i);
            }
            assertEquals(expected, ids, "tutte le righe, nell'ordine, senza duplicati né buchi");
            assertEquals(0, s.openFetchSize().join(), "alla fine il cursore è chiuso");
        }
    }

    @Test
    void unRisultatoSostituitoNonLeggeLeRigheDelNuovo() throws Exception {
        try (Open o = open(new Plugin(), 1000)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows old = select(s, 200);
            ExecutionResult.Rows fresh = (ExecutionResult.Rows) s.execute(
                    "SELECT id FROM t WHERE id > 500 ORDER BY id", page(100)).join();
            assertTrue(fresh.hasMore());
            assertTrue(fresh.cursor() != old.cursor());
            assertInstanceOf(CursorClosedException.class, failure(s.fetchMore(old.cursor(), 200, 0)));
            assertEquals(0, s.pagesFetched(), "la richiesta del risultato di prima non ha letto niente");
            ExecutionResult.Rows next = s.fetchMore(fresh.cursor(), 100, 0).join();
            assertEquals(601, ((Number) next.rows().getFirst().getFirst()).intValue(),
                    "il risultato nuovo riprende dalla sua riga, senza buchi");
        }
    }

    @Test
    void unaLetturaInCodaPerUnCursoreLasciatoNonLeggeEIlCursoreSiChiude() throws Exception {
        try (Open o = open(new Plugin(), 1000)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = select(s, 200);
            // Il thread della sessione resta occupato: la lettura che segue aspetta in coda.
            CountDownLatch busy = new CountDownLatch(1);
            CountDownLatch go = new CountDownLatch(1);
            CompletableFuture<Long> blocker = s.stream("SELECT 1", page(200), new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) {
                    busy.countDown();
                    try {
                        go.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                @Override
                public void row(List<Object> values) {}

                @Override
                public void end() {}
            });
            assertTrue(busy.await(10, TimeUnit.SECONDS));
            CompletableFuture<ExecutionResult.Rows> queued = s.fetchMore(first.cursor(), 200, 0);
            CompletableFuture<Void> released = s.releaseCursor(first.cursor());
            go.countDown();
            blocker.join();
            assertInstanceOf(CursorClosedException.class, failure(queued));
            released.join();
            assertEquals(0, s.pagesFetched(), "la lettura in coda non ha chiesto righe al driver");
            assertEquals(0, s.openFetchSize().join(), "il cursore è chiuso");
            assertInstanceOf(CursorClosedException.class, failure(s.fetchMore(first.cursor(), 200, 0)));
        }
    }

    @Test
    void lasciareUnCursoreVecchioNonChiudeQuelloDelRisultatoNuovo() throws Exception {
        try (Open o = open(new Plugin(), 1000)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows old = select(s, 200);
            ExecutionResult.Rows fresh = select(s, 200);
            s.releaseCursor(old.cursor()).join();
            assertEquals(200, s.fetchMore(fresh.cursor(), 200, 0).join().rows().size());
            s.releaseCursor(0).join();
            assertEquals(200, s.fetchMore(fresh.cursor(), 200, 0).join().rows().size());
        }
    }

    private static Plugin withCursors(FetchStrategy.ServerCursors cursors) {
        Plugin plugin = new Plugin();
        plugin.strategy = new FetchStrategy() {
            @Override
            public ServerCursors serverCursors() {
                return cursors;
            }
        };
        return plugin;
    }

    @Test
    void laSessioneDiceQuandoIlDriverTieneInMemoriaTuttoIlRisultato() throws Exception {
        try (Open o = open(withCursors(FetchStrategy.ServerCursors.NEVER), 1000)) {
            assertTrue(o.session().driverHoldsWholeResult(), "un driver che non legge mai a blocchi");
            o.session().setAutoCommit(false).join();
            assertTrue(o.session().driverHoldsWholeResult(), "nemmeno con l'auto-commit spento");
        }
        try (Open o = open(withCursors(FetchStrategy.ServerCursors.WITHOUT_AUTOCOMMIT), 1000)) {
            assertTrue(o.session().driverHoldsWholeResult(), "in auto-commit legge tutto");
            o.session().setAutoCommit(false).join();
            assertFalse(o.session().driverHoldsWholeResult(), "con l'auto-commit spento legge a blocchi");
        }
        try (Open o = open(withCursors(FetchStrategy.ServerCursors.ALWAYS), 1000)) {
            assertFalse(o.session().driverHoldsWholeResult(), "legge sempre a blocchi");
        }
        try (Open o = open(withCursors(FetchStrategy.ServerCursors.UNKNOWN), 1000)) {
            assertFalse(o.session().driverHoldsWholeResult(), "se non si sa, la griglia non lo dice");
        }
    }

    @Test
    void leggereAPagineNonCambiaLAutoCommitNemmenoSeICursoriLoVorrebberoSpento() throws Exception {
        Plugin plugin = new Plugin();
        plugin.strategy = new FetchStrategy() {
            @Override
            public ServerCursors serverCursors() {
                return ServerCursors.WITHOUT_AUTOCOMMIT;
            }
        };
        try (Open o = open(plugin, 1000)) {
            DatabaseSession s = o.session();
            assertTrue(s.isAutoCommit());
            assertFalse(s.serverCursorsActive(), "in auto-commit questo driver legge tutto: la sessione lo dice");
            ExecutionResult.Rows first = select(s, 200);
            assertTrue(o.connection().getAutoCommit(), "la prima pagina non spegne l'auto-commit");
            s.fetchMore(first.cursor(), 200, 0).join();
            s.releaseCursor(first.cursor()).join();
            assertTrue(o.connection().getAutoCommit(), "né le pagine successive, né la chiusura del cursore");
            assertTrue(s.isAutoCommit());
            assertFalse(s.transactionPending());
            s.setAutoCommit(false).join();
            assertTrue(s.serverCursorsActive(), "se l'auto-commit lo spegne l'utente, i cursori valgono");
        }
    }

    @Test
    void laLetturaInteraUsaLeRigheDellaStrategia() throws Exception {
        Plugin plugin = new Plugin();
        AtomicInteger asked = new AtomicInteger();
        plugin.strategy = new FetchStrategy() {
            @Override
            public int streamFetchSize(int preferred) {
                asked.set(preferred);
                return preferred;
            }
        };
        try (Open o = open(plugin, 401)) {
            List<Integer> ids = new ArrayList<>();
            long n = o.session().stream("SELECT id FROM t ORDER BY id", new ExecutionOptions(123, 200, false),
                    new RowSink() {
                        @Override
                        public void start(List<ColumnInfo> columns) {}

                        @Override
                        public void row(List<Object> values) {
                            ids.add(((Number) values.getFirst()).intValue());
                        }

                        @Override
                        public void end() {}
                    }).join();
            assertEquals(401, n);
            assertEquals(401, ids.getLast());
            assertEquals(123, asked.get(), "le righe per viaggio dell'utente arrivano alla strategia");
            assertTrue(o.connection().getAutoCommit(), "dopo la lettura l'auto-commit è quello di prima");
        }
    }
}
