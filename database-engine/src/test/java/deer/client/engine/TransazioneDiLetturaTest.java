package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.FetchStrategy;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * La transazione di lettura della sessione, su H2 con un plugin che la chiede
 * come PostgreSQL: per chi usa la sessione l'auto-commit resta acceso, la
 * transazione si chiude prima di ogni altra operazione e nessuna riga si
 * perde o si ripete. Il server vero è in {@code LiveReadTransactionTest}.
 */
class TransazioneDiLetturaTest {
    private static final AtomicInteger NAMES = new AtomicInteger();
    private static final String READ = "SELECT id FROM t ORDER BY id";
    private static final int ROWS = 3000;

    private static final class Plugin implements DatabasePlugin {
        volatile boolean allowed = true;
        /** Falso come dopo un BEGIN scritto a mano. */
        volatile boolean outside = true;
        /** Il catalogo non risponde. */
        volatile boolean brokenCatalog;
        /** La risposta del controllo: falso come per una vista o un piano parallelo. */
        volatile boolean blocks = true;
        /** Quante volte il controllo è stato chiesto. */
        final AtomicInteger checks = new AtomicInteger();
        /** Il prossimo controllo aspetta che la prova lo lasci andare. */
        volatile CountDownLatch hold;
        final CountDownLatch checking = new CountDownLatch(1);
        /** Come {@link #hold}, per la prima domanda al server, che non passa da uno statement in corso. */
        volatile CountDownLatch holdPermission;
        /** La lettura del resto si ferma finché non la si interrompe. */
        volatile boolean stall;
        /** L'errore della prossima istruzione. */
        final AtomicReference<SQLException> failure = new AtomicReference<>();
        final CountDownLatch stalled = new CountDownLatch(1);
        final CountDownLatch interrupted = new CountDownLatch(1);

        @Override
        public boolean outsideTransaction(Connection connection) {
            return outside;
        }

        @Override
        public boolean readsInBlocks(Connection connection, String sql, String table, List<String> columns,
                int pageSize, Consumer<Statement> running) throws SQLException {
            checks.incrementAndGet();
            CountDownLatch wait = hold;
            if (wait != null) {
                hold = null;
                checking.countDown();
                try {
                    wait.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new SQLException(e);
                }
            }
            if (brokenCatalog) {
                throw new SQLException("catalogo non leggibile, per prova");
            }
            return blocks;
        }

        @Override
        public void interruptRead(Connection connection, Statement statement) {
            interrupted.countDown();
        }

        @Override
        public boolean refusedReadTransaction(SQLException error) {
            return error.getMessage().startsWith("transaction blocks not allowed");
        }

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
            return new FetchStrategy() {
                @Override
                public ServerCursors serverCursors() {
                    return ServerCursors.WITHOUT_AUTOCOMMIT;
                }
            };
        }

        @Override
        public boolean readsInOwnTransaction(Connection connection) throws SQLException {
            CountDownLatch wait = holdPermission;
            if (wait != null) {
                holdPermission = null;
                checking.countDown();
                try {
                    wait.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new SQLException(e);
                }
            }
            return allowed;
        }
    }

    /** La sessione, la sua connessione (per guardare l'auto-commit vero) e una seconda per guardare i dati. */
    private record Open(DatabaseSession session, Connection raw, Connection other) implements AutoCloseable {
        @Override
        public void close() throws SQLException {
            session.close();
            other.close();
        }
    }

    private static Open open(Plugin plugin, AtomicBoolean refuseAutoCommit) throws SQLException {
        String name = "lettura" + NAMES.incrementAndGet();
        ConnectionProfile p = new ConnectionProfile("l", "prova", "prova", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
        String url = "jdbc:h2:mem:" + name;
        Connection raw = DriverManager.getConnection(url, "sa", "");
        Connection other = DriverManager.getConnection(url, "sa", "");
        try (Statement st = other.createStatement()) {
            st.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome VARCHAR(40))");
            st.execute("INSERT INTO t SELECT x, 'n' || x FROM SYSTEM_RANGE(1, " + ROWS + ")");
        }
        // Una connessione che, a richiesta, non riaccende l'auto-commit.
        Connection main = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (refuseAutoCommit.get() && method.getName().equals("setAutoCommit") && (boolean) args[0]) {
                        throw new SQLException("auto-commit non riacceso, per prova");
                    }
                    Object result = call(method, raw, args);
                    return method.getName().equals("createStatement")
                            ? statement((Statement) result, plugin) : result;
                });
        ConnectionFactory.Opener opener = () -> {
            try {
                return DriverManager.getConnection(url, "sa", "");
            } catch (SQLException e) {
                throw deer.client.db.DatabaseException.of(e);
            }
        };
        return new Open(new DatabaseSession(p, plugin, main, opener, opener, null), raw, other);
    }

    private static Object call(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** Uno statement con i guasti chiesti al plugin di prova. */
    private static Statement statement(Statement real, Plugin plugin) {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                new Class<?>[] {Statement.class}, (proxy, method, args) -> {
                    if (method.getName().equals("execute")) {
                        SQLException failure = plugin.failure.getAndSet(null);
                        if (failure != null) {
                            throw failure;
                        }
                    }
                    Object result = call(method, real, args);
                    return method.getName().equals("getResultSet") ? resultSet((ResultSet) result, plugin) : result;
                });
    }

    private static ResultSet resultSet(ResultSet real, Plugin plugin) {
        AtomicBoolean rest = new AtomicBoolean();
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class}, (proxy, method, args) -> {
                    if (method.getName().equals("setFetchSize") && (int) args[0] == 0) {
                        rest.set(true);
                    }
                    if (method.getName().equals("next") && rest.get() && plugin.stall) {
                        plugin.stalled.countDown();
                        if (!plugin.interrupted.await(30, TimeUnit.SECONDS)) {
                            throw new SQLException("nessuno ha interrotto la lettura");
                        }
                        throw new SQLException("lettura interrotta", "57014");
                    }
                    return call(method, real, args);
                });
    }

    private static Open open() throws SQLException {
        return open(new Plugin(), new AtomicBoolean());
    }

    private static ExecutionResult.Rows read(DatabaseSession s, String sql) {
        return (ExecutionResult.Rows) s.execute(sql, new ExecutionOptions(500, 200, false)).join();
    }

    private static List<Integer> ids(DatabaseSession s, ExecutionResult.Rows first) {
        List<Integer> ids = new ArrayList<>();
        first.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
        ExecutionResult.Rows page = first;
        while (page.hasMore()) {
            page = s.fetchMore(first.cursor(), 200, 0).join();
            page.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
        }
        return ids;
    }

    private static List<Integer> all() {
        return IntStream.rangeClosed(1, ROWS).boxed().toList();
    }

    private static void assertStillAutoCommit(DatabaseSession s) {
        assertTrue(s.isAutoCommit(), "per chi usa la sessione l'auto-commit resta acceso");
        assertFalse(s.transactionPending());
        assertTrue(s.transactionLog().isEmpty());
    }

    @Test
    void laTransazioneFinisceConIlRisultatoELUtenteRestaInAutoCommit() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            assertFalse(o.raw().getAutoCommit(), "la transazione di lettura è aperta");
            assertStillAutoCommit(s);
            assertFalse(s.driverHoldsWholeResult(first.cursor()), "si legge a blocchi");
            assertTrue(s.driverHoldsWholeResult(), "la connessione, per chi la usa, è in auto-commit");
            assertEquals(all(), ids(s, first));
            assertTrue(o.raw().getAutoCommit(), "finito il risultato, finita la transazione");
        }
    }

    @Test
    void leColonneAssegnateDalServerNonPortanoQuiIlRestoDelRisultato() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            // Il resto non deve arrivare per il tempo passato, che qui non si prova.
            s.readIdle(Duration.ofMinutes(5));
            ExecutionResult.Rows first = read(s, READ);
            MetaNode table = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", true);
            s.assignedColumns(s.metadata().tableInfo(table).join()).join();
            assertFalse(o.raw().getAutoCommit(), "la transazione di lettura è ancora aperta");
            assertFalse(s.driverHoldsWholeResult(first.cursor()), "si legge ancora a blocchi");
            assertEquals(all(), ids(s, first));
            assertTrue(o.raw().getAutoCommit());
        }
    }

    @Test
    void unRisultatoFermoFinisceNelClientELaTransazioneSiChiude() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            s.readIdle(Duration.ofMillis(50));
            ExecutionResult.Rows first = read(s, READ);
            s.wholeResultLoaded(first.cursor()).get(30, TimeUnit.SECONDS);
            assertTrue(o.raw().getAutoCommit());
            assertTrue(s.driverHoldsWholeResult(first.cursor()), "adesso il resto è tutto nel client");
            assertStillAutoCommit(s);
            assertEquals(all(), ids(s, first));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"query", "commit", "rollback", "autocommit", "isolamento", "keepalive"})
    void ogniAltraOperazioneTrovaLaTransazioneChiusaEIlRisultatoIntero(String what) throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            switch (what) {
                case "query" -> s.query(new BoundStatement("SELECT id FROM t WHERE id = 1", List.of()), 10).join();
                case "commit" -> s.commit().join();
                case "rollback" -> s.rollback().join();
                case "autocommit" -> s.setAutoCommit(true).join();
                case "isolamento" -> s.currentIsolation().join();
                default -> s.ping().join();
            }
            assertTrue(o.raw().getAutoCommit());
            assertEquals(all(), ids(s, first));
        }
    }

    @Test
    void unaModificaDopoUnaLetturaSiConfermaSubito() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            s.execute("INSERT INTO t VALUES (100000, 'x')", ExecutionOptions.DEFAULT).join();
            assertStillAutoCommit(s);
            assertTrue(o.raw().getAutoCommit());
            try (Statement st = o.other().createStatement();
                    var rs = st.executeQuery("SELECT COUNT(*) FROM t WHERE id = 100000")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "la modifica è confermata");
            }
            assertTrue(s.fetchMore(first.cursor(), 200, 0).handle((r, e) -> e != null).join(),
                    "il risultato di prima è stato lasciato");
        }
    }

    @Test
    void lasciareIlCursoreOSbagliareIstruzioneRimetteLAutoCommit() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            s.releaseCursor(first.cursor()).join();
            assertTrue(o.raw().getAutoCommit());
            assertTrue(s.execute("SELECT id FROM mancante", ExecutionOptions.DEFAULT)
                    .handle((r, e) -> e != null).join());
            assertTrue(o.raw().getAutoCommit());
            // Un risultato che sta nella prima pagina si conferma subito dopo la consegna.
            assertFalse(read(s, "SELECT id FROM t WHERE id <= 3").hasMore());
            s.openFetchSize().join();
            assertTrue(o.raw().getAutoCommit());
        }
    }

    @Test
    void loStreamELEditorDatiPartonoConLaTransazioneChiusa() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            s.apply(List.of(new BoundStatement("UPDATE t SET nome = 'y' WHERE id = 1", List.of())),
                    ExecutionOptions.DEFAULT).join();
            assertTrue(o.raw().getAutoCommit());
            assertStillAutoCommit(s);
            assertEquals(all(), ids(s, first));
        }
    }

    @Test
    void senzaPermessoOConUnaLetturaNonSempliceLAutoCommitNonSiTocca() throws Exception {
        Plugin refused = new Plugin();
        refused.allowed = false;
        try (Open o = open(refused, new AtomicBoolean())) {
            read(o.session(), READ);
            assertTrue(o.raw().getAutoCommit());
        }
        try (Open o = open()) {
            read(o.session(), "SELECT ABS(id) FROM t");
            assertTrue(o.raw().getAutoCommit(), "una funzione: percorso di sempre");
            o.session().setAutoCommit(false).join();
            read(o.session(), READ);
            o.session().releaseCursor(1).join();
            assertFalse(o.raw().getAutoCommit(), "l'auto-commit spento dall'utente resta spento");
        }
    }

    @Test
    void seLAutoCommitNonSiRiaccendeLaConnessioneSiSostituisce() throws Exception {
        AtomicBoolean refuse = new AtomicBoolean();
        try (Open o = open(new Plugin(), refuse)) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            refuse.set(true);
            s.releaseCursor(first.cursor()).join();
            assertTrue(o.raw().isClosed(), "una connessione senza auto-commit non si usa più");
            var refused = assertThrows(CompletionException.class,
                    () -> s.execute("INSERT INTO t VALUES (100000, 'x')", ExecutionOptions.DEFAULT).join());
            assertEquals(EngineProblem.SESSION_STATE_LOST,
                    ((ExplainedDatabaseException) refused.getCause()).explanation().code(),
                    "la prima istruzione dice che la sessione è persa e non si esegue");
            s.execute("INSERT INTO t VALUES (100000, 'x')", ExecutionOptions.DEFAULT).join();
            try (Statement st = o.other().createStatement();
                    var rs = st.executeQuery("SELECT COUNT(*) FROM t WHERE id = 100000")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1), "sulla connessione nuova la modifica è confermata");
            }
        }
    }

    @Test
    void unaConnessioneCadutaInLetturaNonSiRiapreSenzaLaRiconnessioneAutomatica() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            ExecutionResult.Rows first = read(s, READ);
            o.raw().close();
            s.releaseCursor(first.cursor()).handle((r, e) -> null).join();
            assertTrue(s.execute("DELETE FROM t WHERE id = 1", ExecutionOptions.DEFAULT)
                    .handle((r, e) -> e != null).join(), "come prima: errore, non una connessione nuova");
            try (Statement st = o.other().createStatement();
                    var rs = st.executeQuery("SELECT COUNT(*) FROM t")) {
                assertTrue(rs.next());
                assertEquals(ROWS, rs.getInt(1));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"istruzione", "risultato lasciato", "modifica tenuta"})
    void laLetturaDelRestoSiInterrompeSeIlRisultatoSiLascia(String what) throws Exception {
        Plugin plugin = new Plugin();
        plugin.stall = true;
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            s.readIdle(Duration.ofMillis(50));
            ExecutionResult.Rows first = read(s, READ);
            assertTrue(plugin.stalled.await(30, TimeUnit.SECONDS), "il resto si sta leggendo");
            switch (what) {
                case "istruzione" -> s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT)
                        .get(10, TimeUnit.SECONDS);
                case "risultato lasciato" -> s.releaseCursor(first.cursor()).get(10, TimeUnit.SECONDS);
                default -> {
                    s.executeHeld("UPDATE t SET nome = 'y' WHERE id = 1", ExecutionOptions.DEFAULT)
                            .get(10, TimeUnit.SECONDS);
                    s.endHeld(false).get(10, TimeUnit.SECONDS);
                }
            }
            assertTrue(o.raw().getAutoCommit());
            assertStillAutoCommit(s);
            assertTrue(s.fetchMore(first.cursor(), 200, 0).handle((r, e) -> e != null).join());
        }
    }

    @Test
    void dentroUnaTransazioneApertaAManoOSenzaCatalogoLAutoCommitNonSiTocca() throws Exception {
        Plugin plugin = new Plugin();
        plugin.outside = false;
        try (Open o = open(plugin, new AtomicBoolean())) {
            read(o.session(), READ);
            assertTrue(o.raw().getAutoCommit(), "il server è già in transazione: non si tocca niente");
            plugin.outside = true;
            plugin.brokenCatalog = true;
            assertEquals(all(), ids(o.session(), read(o.session(), READ)), "un controllo fallito non ferma la query");
            assertTrue(o.raw().getAutoCommit());
        }
    }

    @Test
    void dopoUnErroreQualunqueSiLeggeAncoraABlocchi() throws Exception {
        Plugin plugin = new Plugin();
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            plugin.failure.set(new SQLException("connessione caduta, per prova", "08006"));
            assertTrue(s.execute(READ, ExecutionOptions.DEFAULT).handle((r, e) -> e != null).join());
            assertFalse(s.driverHoldsWholeResult(read(s, READ).cursor()));
        }
    }

    @Test
    void ilRifiutoDelPoolerRileggeComeSempreSuUnaConnessioneNuova() throws Exception {
        Plugin plugin = new Plugin();
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            plugin.failure.set(new SQLException("transaction blocks not allowed in statement pooling mode"));
            ExecutionResult.Rows first = read(s, READ);
            assertTrue(o.raw().isClosed(), "la connessione rifiutata si butta");
            assertTrue(s.driverHoldsWholeResult(first.cursor()), "si legge come sempre");
            assertEquals(all(), ids(s, first));
            assertTrue(s.driverHoldsWholeResult(read(s, READ).cursor()), "e non ci si riprova");
        }
    }

    @Test
    void laConfermaInCodaNonChiudeLaTransazioneDellaLetturaDopo() throws Exception {
        Plugin plugin = new Plugin();
        CountDownLatch hold = new CountDownLatch(1);
        plugin.hold = hold;
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            ExecutionOptions options = new ExecutionOptions(500, 200, false);
            var one = s.execute("SELECT id FROM t WHERE id <= 3", options);
            assertTrue(plugin.checking.await(30, TimeUnit.SECONDS));
            // La seconda lettura è in coda prima che la prima chieda la sua conferma.
            var many = s.execute(READ, options);
            hold.countDown();
            assertFalse(((ExecutionResult.Rows) one.get(30, TimeUnit.SECONDS)).hasMore());
            ExecutionResult.Rows first = (ExecutionResult.Rows) many.get(30, TimeUnit.SECONDS);
            // La conferma della prima è passata: la coda è arrivata oltre.
            s.openFetchSize().get(30, TimeUnit.SECONDS);
            assertFalse(o.raw().getAutoCommit(), "la transazione della seconda lettura è ancora aperta");
            assertEquals(all(), ids(s, first));
            assertTrue(o.raw().getAutoCommit());
        }
    }

    @Test
    void chiedendoLePagineDiSeguitoSiContinuaABlocchi() throws Exception {
        Plugin plugin = new Plugin();
        // La lettura del resto non finirebbe: se una pagina la aspettasse, la prova si fermerebbe lì.
        plugin.stall = true;
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            s.readIdle(Duration.ofMinutes(5));
            ExecutionResult.Rows first = read(s, READ);
            ExecutionResult.Rows page = first;
            List<Integer> ids = new ArrayList<>();
            page.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            while (page.hasMore()) {
                assertFalse(s.driverHoldsWholeResult(first.cursor()), "ancora a blocchi");
                page = s.fetchMore(first.cursor(), 200, 0).get(10, TimeUnit.SECONDS);
                page.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            }
            assertEquals(all(), ids);
            assertEquals(1, plugin.stalled.getCount(), "il resto non si è mai chiesto tutto insieme");
            assertTrue(o.raw().getAutoCommit());
        }
    }

    @Test
    void chiSiFermaDopoAlcunePagineNonLasciaLaTransazioneAperta() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            s.readIdle(Duration.ofMinutes(5));
            ExecutionResult.Rows first = read(s, READ);
            s.fetchMore(first.cursor(), 200, 0).get(30, TimeUnit.SECONDS);
            assertFalse(o.raw().getAutoCommit());
            s.readIdle(Duration.ofMillis(50));
            var page = s.fetchMore(first.cursor(), 200, 0).get(30, TimeUnit.SECONDS);
            s.wholeResultLoaded(first.cursor()).get(30, TimeUnit.SECONDS);
            assertTrue(o.raw().getAutoCommit());
            assertEquals(all().subList(first.rows().size() + 200, ROWS), ids(s, page), "nessuna riga persa o doppia");
        }
    }

    @Test
    void chiVuoleTutteLeRighePortaSubitoIlRestoNelClient() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            s.readIdle(Duration.ofMinutes(5));
            ExecutionResult.Rows first = read(s, READ);
            s.wantWholeResult(first.cursor() + 1);
            var second = s.fetchMore(first.cursor(), 200, 0).get(30, TimeUnit.SECONDS);
            assertFalse(s.driverHoldsWholeResult(first.cursor()), "un altro cursore non conta");
            s.wantWholeResult(first.cursor());
            s.wholeResultLoaded(first.cursor()).get(30, TimeUnit.SECONDS);
            assertTrue(o.raw().getAutoCommit());
            assertEquals(all().subList(first.rows().size(), ROWS), ids(s, second));
        }
    }

    @Test
    void chiScorreTroppoALungoPortaIlRestoNelClient() throws Exception {
        try (Open o = open()) {
            DatabaseSession s = o.session();
            s.readIdle(Duration.ofMinutes(5));
            s.readLongest(Duration.ZERO);
            ExecutionResult.Rows first = read(s, READ);
            List<Integer> ids = new ArrayList<>();
            ExecutionResult.Rows page = first;
            page.rows().forEach(r -> ids.add(((Number) r.getFirst()).intValue()));
            assertFalse(s.driverHoldsWholeResult(first.cursor()), "ancora a blocchi");
            page = s.fetchMore(first.cursor(), 200, 0).get(30, TimeUnit.SECONDS);
            s.wholeResultLoaded(first.cursor()).get(30, TimeUnit.SECONDS);
            assertTrue(o.raw().getAutoCommit());
            assertTrue(s.driverHoldsWholeResult(first.cursor()));
            // L'ultima pagina porta lo stesso cursore del risultato: si continua da lei.
            ids.addAll(ids(s, page));
            assertEquals(all(), ids);
        }
    }

    @Test
    void unNoDelControlloSiRicordaFinoAUnaModifica() throws Exception {
        Plugin plugin = new Plugin();
        plugin.blocks = false;
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            read(s, READ);
            read(s, READ);
            assertEquals(1, plugin.checks.get(), "la seconda volta non si richiede al server");
            s.execute("UPDATE t SET nome = 'y' WHERE id = 1", ExecutionOptions.DEFAULT).join();
            plugin.blocks = true;
            assertFalse(s.driverHoldsWholeResult(read(s, READ).cursor()));
            assertEquals(2, plugin.checks.get());
            read(s, READ);
            assertEquals(3, plugin.checks.get(), "un sì si richiede ogni volta");
        }
    }

    @Test
    void unAnnullamentoDuranteIlControlloFermaLIstruzione() throws Exception {
        Plugin plugin = new Plugin();
        CountDownLatch hold = new CountDownLatch(1);
        plugin.hold = hold;
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            var result = s.execute(READ, ExecutionOptions.DEFAULT);
            assertTrue(plugin.checking.await(30, TimeUnit.SECONDS));
            s.cancel();
            hold.countDown();
            assertTrue(result.handle((r, e) -> e != null).get(30, TimeUnit.SECONDS), "non si esegue");
            assertTrue(o.raw().getAutoCommit());
            assertEquals(all(), ids(s, read(s, READ)), "la sessione resta usabile");
        }
    }

    @Test
    void unAnnullamentoDuranteLaPrimaDomandaAlServerFermaLIstruzione() throws Exception {
        Plugin plugin = new Plugin();
        CountDownLatch hold = new CountDownLatch(1);
        plugin.holdPermission = hold;
        try (Open o = open(plugin, new AtomicBoolean())) {
            DatabaseSession s = o.session();
            var result = s.execute(READ, ExecutionOptions.DEFAULT);
            assertTrue(plugin.checking.await(30, TimeUnit.SECONDS));
            s.cancel();
            hold.countDown();
            Throwable failure = result.handle((r, e) -> e).get(30, TimeUnit.SECONDS);
            assertTrue(failure != null, "non si esegue");
            Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
            assertEquals(EngineProblem.STATEMENT_CANCELLED,
                    ((ExplainedDatabaseException) cause).explanation().code());
            assertTrue(o.raw().getAutoCommit());
        }
    }
}
