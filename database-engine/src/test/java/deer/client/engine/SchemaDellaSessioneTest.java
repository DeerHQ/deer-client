package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.RowSink;
import deer.client.db.TableOrigin;
import deer.client.sql.SingleTableSelect;
import deer.client.sql.SqlFlavor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Lo schema della sessione e la tabella che una lettura legge, su H2 con un plugin di prova: ciò che
 * succede dopo una riconnessione, alla fine di una transazione, con «Annulla» e con un driver vecchio.
 */
class SchemaDellaSessioneTest {
    private static final AtomicInteger NAMES = new AtomicInteger();
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();

    private static final class Plugin implements DatabasePlugin {
        /** Vero come per Snowflake e Trino: lo schema scelto non si sa rimettere. */
        volatile boolean catalogs;
        /** Lo schema che il server dice di avere; {@code null} per chiederlo a H2. */
        volatile String schema;
        /** Vero se dall'ultima fine di transazione la connessione ha chiesto qualcosa al server. */
        final AtomicBoolean open = new AtomicBoolean();
        /** Vero come per un driver JDBC precedente alla 4.1. */
        volatile boolean oldDriver;
        /** La ricerca della tabella resta ferma, come dietro un blocco, finché non la si annulla. */
        volatile boolean blocked;
        final CountDownLatch locating = new CountDownLatch(1);
        final CountDownLatch cancelled = new CountDownLatch(1);

        @Override
        public Optional<String> currentSchema(Connection connection) throws SQLException {
            String real = connection.getSchema();
            return Optional.of(schema != null ? schema : real);
        }

        @Override
        public Optional<String> setSchemaSql(String name) {
            return Optional.of("SET SCHEMA " + name);
        }

        @Override
        public boolean usesCatalogs() {
            return catalogs;
        }

        @Override
        public boolean outsideTransaction(Connection connection) {
            return !open.get();
        }

        @Override
        public Optional<TableOrigin> locateTable(Connection connection, SingleTableSelect source,
                Consumer<Statement> running) throws SQLException {
            if (!blocked) {
                return DatabasePlugin.super.locateTable(connection, source, running);
            }
            running.accept((Statement) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {Statement.class}, (proxy, method, args) -> {
                        if (method.getName().equals("cancel")) {
                            cancelled.countDown();
                        }
                        return null;
                    }));
            locating.countDown();
            try {
                cancelled.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new SQLException(e);
            }
            throw new SQLException("ricerca annullata, per prova");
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
    }

    /** La sessione, e un'altra connessione che tiene vivo il database e guarda i dati. */
    private record Open(DatabaseSession session, Connection other) implements AutoCloseable {
        /** I nomi nelle due tabelle: quella di PUBLIC e quella di ALTRO. */
        List<String> names() throws SQLException {
            try (Statement st = other.createStatement(); var rs = st.executeQuery(
                    "SELECT (SELECT nome FROM PUBLIC.t), (SELECT nome FROM ALTRO.t)")) {
                rs.next();
                return List.of(rs.getString(1), rs.getString(2));
            }
        }

        @Override
        public void close() throws SQLException {
            session.close();
            other.close();
        }
    }

    private static Open open(Plugin plugin, boolean autoCommit) throws SQLException {
        String name = "schema" + NAMES.incrementAndGet();
        String url = "jdbc:h2:mem:" + name;
        ConnectionProfile p = new ConnectionProfile(name, "prova", "prova", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, autoCommit, false);
        Connection other = DriverManager.getConnection(url, "sa", "");
        try (Statement st = other.createStatement()) {
            st.execute("CREATE SCHEMA ALTRO");
            for (String schema : List.of("PUBLIC", "ALTRO")) {
                st.execute("CREATE TABLE " + schema + ".t (id INTEGER PRIMARY KEY, nome VARCHAR(40))");
                st.execute("INSERT INTO " + schema + ".t VALUES (1, '" + schema + "')");
            }
        }
        ConnectionFactory.Opener opener = () -> {
            try {
                return connection(url, plugin);
            } catch (SQLException e) {
                throw DatabaseException.of(e);
            }
        };
        Connection main = connection(url, plugin);
        main.setAutoCommit(autoCommit);
        return new Open(new DatabaseSession(p, plugin, main, opener, opener, null), other);
    }

    /** Una connessione che ricorda se c'è una transazione, e che a richiesta non conosce {@code getSchema}. */
    private static Connection connection(String url, Plugin plugin) throws SQLException {
        Connection real = DriverManager.getConnection(url, "sa", "");
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getSchema" -> {
                            if (plugin.oldDriver) {
                                throw new AbstractMethodError("getSchema");
                            }
                            plugin.open.set(true);
                        }
                        case "createStatement", "prepareStatement" -> plugin.open.set(true);
                        case "commit", "rollback", "setAutoCommit" -> plugin.open.set(false);
                        default -> { }
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static Object code(CompletableFuture<?> work) throws Exception {
        Throwable error = work.handle((r, e) -> e).get(30, TimeUnit.SECONDS);
        assertNotNull(error, "non doveva riuscire");
        Throwable cause = error instanceof CompletionException ? error.getCause() : error;
        return assertInstanceOf(ExplainedDatabaseException.class, cause).explanation().code();
    }

    /** Le strade che eseguono il testo dell'utente: tutte, non solo {@code execute}. */
    @ParameterizedTest
    @ValueSource(strings = {"execute", "modifica protetta", "export", "prova a vuoto", "piano"})
    void senzaLoSchemaSceltoLaPrimaIstruzioneDopoLaRiconnessioneNonParte(String how) throws Exception {
        Plugin plugin = new Plugin();
        plugin.catalogs = true;
        try (Open o = open(plugin, true)) {
            DatabaseSession s = o.session();
            s.execute("SET SCHEMA ALTRO", YES).join();
            s.forceClose().get(30, TimeUnit.SECONDS);
            String update = "UPDATE t SET nome = 'x' WHERE id = 1";
            AtomicInteger exported = new AtomicInteger();
            assertEquals(EngineProblem.SCHEMA_NOT_RESTORED, code(switch (how) {
                case "execute" -> s.execute(update, YES);
                case "modifica protetta" -> s.executeHeld(update, YES);
                case "export" -> s.stream("SELECT nome FROM t", YES, counting(exported));
                case "prova a vuoto" -> DryRun.run(s, List.of(update));
                default -> s.explain("SELECT nome FROM t", false, YES);
            }), how);
            assertEquals(List.of("PUBLIC", "ALTRO"), o.names());
            assertEquals(0, exported.get(), "nessuna riga della tabella sbagliata");
            assertFalse(s.hasHeldChange());
            // L'avviso si dà una volta sola: dopo la sessione si usa.
            s.execute("SELECT nome FROM t", YES).get(30, TimeUnit.SECONDS);
        }
    }

    /** Con cataloghi e schemi il vuoto della riconnessione non cancella lo schema scelto di nuovo. */
    @Test
    void loSchemaSceltoDiNuovoDopoLaRiconnessioneResta() throws Exception {
        Plugin plugin = new Plugin();
        plugin.catalogs = true;
        try (Open o = open(plugin, true)) {
            DatabaseSession s = o.session();
            // Due volte: anche la scelta nuova si perde con la connessione, e si dice.
            for (int i = 0; i < 2; i++) {
                s.execute("SET SCHEMA ALTRO", YES).join();
                assertEquals(Optional.empty(), s.movedSchema(), "il selettore tiene la scelta");
                s.forceClose().get(30, TimeUnit.SECONDS);
                assertEquals(EngineProblem.SCHEMA_NOT_RESTORED, code(s.execute("SELECT nome FROM t", YES)));
                assertEquals("", s.movedSchema().orElseThrow());
            }
        }
    }

    /** Il ripristino riesce ma porta altrove, come «$user» di PostgreSQL dopo un SET ROLE perso. */
    @Test
    void unRipristinoChePortaInUnAltroSchemaSiDice() throws Exception {
        Plugin plugin = new Plugin();
        try (Open o = open(plugin, true)) {
            DatabaseSession s = o.session();
            s.execute("SET SCHEMA ALTRO", YES).join();
            s.forceClose().get(30, TimeUnit.SECONDS);
            var same = (ExecutionResult.Rows) s.execute("SELECT nome FROM t", YES).get(30, TimeUnit.SECONDS);
            assertEquals("ALTRO", same.rows().getFirst().getFirst(), "ripristinato: nessun avviso");

            plugin.schema = "PUBLIC";
            s.forceClose().get(30, TimeUnit.SECONDS);
            assertEquals(EngineProblem.SCHEMA_NOT_RESTORED,
                    code(s.execute("UPDATE t SET nome = 'x' WHERE id = 1", YES)));
            assertEquals(List.of("PUBLIC", "ALTRO"), o.names());
            assertEquals("PUBLIC", s.movedSchema().orElseThrow(), "il selettore dice dove si è davvero");
        }
    }

    private static RowSink counting(AtomicInteger rows) {
        return new RowSink() {
            @Override
            public void start(List<ColumnInfo> columns) {
                // Le colonne non servono.
            }

            @Override
            public void row(List<Object> row) {
                rows.incrementAndGet();
            }

            @Override
            public void end() {
                // Niente da chiudere.
            }
        };
    }

    @Test
    void rileggereLoSchemaDopoIlCommitNonApreUnaTransazione() throws Exception {
        Plugin plugin = new Plugin();
        try (Open o = open(plugin, false)) {
            DatabaseSession s = o.session();
            s.execute("SET SCHEMA ALTRO", YES).join();
            assertEquals("ALTRO", s.movedSchema().orElseThrow());
            plugin.schema = "riletto";
            s.commit().join();
            assertEquals("riletto", s.movedSchema().orElseThrow());
            assertFalse(plugin.open.get(), "dopo il commit la sessione è fuori da transazioni");
            s.execute("UPDATE t SET nome = 'x' WHERE id = 1", YES).join();
            s.rollback().join();
            assertFalse(plugin.open.get(), "dopo il rollback la sessione è fuori da transazioni");
        }
    }

    /** Gli annullamenti che non passano da Commit e Rollback riportano indietro anche lo schema. */
    @ParameterizedTest
    @ValueSource(strings = {"dopo un errore", "auto-commit", "savepoint"})
    void ogniAnnullamentoRileggeLoSchema(String how) throws Exception {
        Plugin plugin = new Plugin();
        try (Open o = open(plugin, false)) {
            DatabaseSession s = o.session();
            s.execute("SAVEPOINT prima", YES).join();
            plugin.schema = "filiale";
            // Una lettura che cambia lo schema, come fa set_config: non lascia modifiche in sospeso.
            s.execute("SELECT 'set_config' AS x", YES).join();
            assertEquals("filiale", s.movedSchema().orElseThrow());
            assertFalse(s.transactionPending());
            plugin.schema = "public";
            switch (how) {
                case "dopo un errore" -> s.clearFailure().join();
                case "auto-commit" -> s.setAutoCommit(true).join();
                default -> s.execute("ROLLBACK TO SAVEPOINT prima", YES).join();
            }
            assertEquals("public", s.movedSchema().orElseThrow());
        }
    }

    @Test
    void annullaFermaAncheLaRicercaDellaTabella() throws Exception {
        Plugin plugin = new Plugin();
        plugin.blocked = true;
        try (Open o = open(plugin, true)) {
            DatabaseSession s = o.session();
            var read = s.execute("SELECT id, nome FROM t", YES.withLocateTable(true));
            assertTrue(plugin.locating.await(30, TimeUnit.SECONDS));
            s.cancel();
            assertEquals(EngineProblem.STATEMENT_CANCELLED, code(read), "la lettura non parte");
            assertEquals(0, plugin.cancelled.getCount(), "l'annullamento arriva al driver");
            plugin.blocked = false;
            var again = (ExecutionResult.Rows) s.execute("SELECT id, nome FROM t", YES.withLocateTable(true)).join();
            assertEquals("PUBLIC", again.origin().schema());
        }
    }

    @Test
    void unDriverSenzaGetSchemaLeggeLoStessoMaNonSiModifica() throws Exception {
        Plugin plugin = new Plugin();
        plugin.oldDriver = true;
        try (Open o = open(plugin, true)) {
            var rows = (ExecutionResult.Rows) o.session()
                    .execute("SELECT id, nome FROM t", YES.withLocateTable(true)).get(30, TimeUnit.SECONDS);
            assertEquals(1, rows.rows().size());
            assertNull(rows.origin());
        }
    }
}
