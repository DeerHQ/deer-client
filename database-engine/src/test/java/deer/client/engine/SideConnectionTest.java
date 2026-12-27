package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Le letture fuori dall'editor (stime, ricerca nei dati, confronto, copia)
 * usano una connessione laterale riusata, non una nuova a ogni operazione, e restano fuori dalla transazione
 * dell'editor.
 */
class SideConnectionTest {

    /** Apre connessioni H2 in memoria sullo stesso database e le conta. */
    private static final class Counting implements ConnectionFactory.Opener {
        final AtomicInteger opened = new AtomicInteger();
        private final String name;
        private final boolean autoCommit;

        Counting(String name, boolean autoCommit) {
            this.name = name;
            this.autoCommit = autoCommit;
        }

        @Override
        public Connection open() throws DatabaseException {
            opened.incrementAndGet();
            try {
                Connection c = DriverManager.getConnection("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", "sa", "");
                c.setAutoCommit(autoCommit);
                return c;
            } catch (SQLException e) {
                throw DatabaseException.of(e);
            }
        }
    }

    private static DatabaseSession session(String name, boolean autoCommit, Counting side) throws Exception {
        ConnectionProfile p = new ConnectionProfile("laterale-" + name, "stime", "h2", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, autoCommit, false);
        Connection main = new Counting(name, autoCommit).open();
        return new DatabaseSession(p, PluginRegistry.load().byId("h2").orElseThrow(), main, side);
    }

    private static long count(Connection c, String table) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void leStimeRiusanoUnaSolaConnessioneLaterale() throws Exception {
        Counting side = new Counting("riuso", true);
        try (DatabaseSession s = session("riuso", true, side)) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            MetaNode t = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", false);
            for (int i = 0; i < 5; i++) {
                ExecutionEstimates.tableRows(s, t).join();
                ExecutionEstimates.affectedRows(s, "UPDATE t SET id = id + 1").join();
            }
            assertEquals(1, side.opened.get(), "una connessione aperta per dieci stime");
            assertEquals(1, s.sideConnectionsOpen());
        }
    }

    @Test
    void unaStimaNonVedeLaTransazioneApertaDellEditor() throws Exception {
        Counting side = new Counting("transazione", true);
        try (DatabaseSession s = session("transazione", false, side)) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertEquals(0L, (long) s.<Long>withSideConnection(c -> count(c, "t")), "la riga non confermata non si vede");
            assertTrue(s.hasOpenTransaction(), "la transazione dell'editor resta aperta");
        }
    }

    @Test
    void unaTransazioneLasciataApertaDaUnaStimaSiAnnulla() throws Exception {
        Counting side = new Counting("annulla", false);
        try (Connection setup = new Counting("annulla", true).open(); Statement st = setup.createStatement();
                SideConnection estimates = new SideConnection(side)) {
            st.execute("CREATE TABLE t (id INT PRIMARY KEY)");
            estimates.use(c -> {
                try (Statement w = c.createStatement()) {
                    return w.executeUpdate("INSERT INTO t VALUES (1)");
                }
            });
            assertEquals(0L, count(setup, "t"), "la stima non lascia modifiche in sospeso");
            assertEquals(1, side.opened.get());
        }
    }

    @Test
    void dopoUnErroreDiConnessioneLaStimaDopoNeApreUnaNuova() throws Exception {
        Counting side = new Counting("errore", true);
        try (SideConnection estimates = new SideConnection(side)) {
            assertThrows(SQLException.class, () -> estimates.use(c -> {
                throw new SQLException("connessione caduta", "08006");
            }));
            assertFalse(estimates.isOpen(), "una connessione caduta si butta");
            assertEquals(1L, (long) estimates.use(c -> 1L));
            assertEquals(2, side.opened.get());
        }
    }

    @Test
    void unErroreDellaStimaNonButtaLaConnessione() throws Exception {
        Counting side = new Counting("sintassi", true);
        try (SideConnection estimates = new SideConnection(side)) {
            assertThrows(SQLException.class, () -> estimates.use(c -> count(c, "non_esiste")));
            assertEquals(1L, (long) estimates.use(c -> 1L));
            assertEquals(1, side.opened.get());
        }
    }

    @Test
    void senzaStimeLaConnessioneSiChiudeDaSola() throws Exception {
        Counting side = new Counting("rilascio", true);
        try (SideConnection estimates = new SideConnection(side, Duration.ofMillis(50))) {
            estimates.use(c -> 1L);
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (estimates.isOpen() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertFalse(estimates.isOpen());
            estimates.use(c -> 1L);
            assertEquals(2, side.opened.get(), "la stima dopo la riapre");
        }
    }

    @Test
    void chiusaLaSessioneLeStimeNonApronoConnessioni() throws Exception {
        Counting side = new Counting("chiusa", true);
        DatabaseSession s = session("chiusa", true, side);
        s.withSideConnection(c -> 1L);
        s.close();
        assertEquals(0, s.sideConnectionsOpen());
        assertThrows(DatabaseException.class, () -> s.withSideConnection(c -> 1L));
        assertEquals(1, side.opened.get());
    }

    // ------------------------------------------------------------------ operazioni

    private static final MetaNode T = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", false);

    /** Una sequenza interattiva: esecuzione, stime, ricerca nei dati, confronto e copia dalla stessa sessione. */
    private static void interactiveRound(DatabaseSession s, DatabaseSession target) throws Exception {
        s.execute("SELECT * FROM t", ExecutionOptions.DEFAULT).join();
        ExecutionEstimates.tableRows(s, T).join();
        ExecutionEstimates.affectedRows(s, "UPDATE t SET v = v").join();
        new DataSearch(s).run(null, "PUBLIC", "alfa", 10, hit -> {}).join();
        new DataCompare().run(new DataCompare.Source(s, "SELECT id, v FROM t ORDER BY id"),
                new DataCompare.Source(target, "SELECT id, v FROM t ORDER BY id"), java.util.List.of("ID")).join();
    }

    @Test
    void leOperazioniInterattiveRipetuteNonApronoConnessioniNuove() throws Exception {
        Counting side = new Counting("ripetute", true);
        Counting otherSide = new Counting("ripetute2", true);
        try (DatabaseSession s = session("ripetute", true, side);
                DatabaseSession other = session("ripetute2", true, otherSide)) {
            for (DatabaseSession x : java.util.List.of(s, other)) {
                x.execute("CREATE TABLE t (id INT PRIMARY KEY, v VARCHAR(20))", ExecutionOptions.DEFAULT).join();
                x.execute("INSERT INTO t VALUES (1, 'alfa'), (2, 'beta')", ExecutionOptions.DEFAULT).join();
            }
            String id = s.profile().id();
            ConnectionCounter.Counts start = ConnectionCounter.of(id);
            interactiveRound(s, other);
            ConnectionCounter.Counts first = ConnectionCounter.of(id).minus(start);
            assertEquals(1, first.side(), "la prima sequenza apre la laterale una volta: " + first);
            assertEquals(1, first.total(), "e nient'altro: " + first);

            ConnectionCounter.Counts before = ConnectionCounter.of(id);
            for (int i = 0; i < 20; i++) {
                interactiveRound(s, other);
            }
            ConnectionCounter.Counts after = ConnectionCounter.of(id).minus(before);
            assertEquals(0, after.total(), "venti sequenze ripetute, nessuna connessione nuova: " + after);
            assertEquals(1, side.opened.get());
            assertEquals(1, otherSide.opened.get(), "anche l'altra parte del confronto riusa la sua");
            assertEquals(1, s.sideConnectionsOpen());
        }
    }

    @Test
    void ilContatoreDistingueEditorMetadatiELaterale() throws Exception {
        Counting side = new Counting("ruoli", true);
        ConnectionCounter.Counts start = ConnectionCounter.of("laterale-ruoli");
        try (DatabaseSession s = session("ruoli", true, side)) {
            assertEquals(new ConnectionCounter.Counts(1, 0, 0, 0, 0), ConnectionCounter.of("laterale-ruoli")
                    .minus(start), "l'apertura della sessione è la connessione dell'editor");
            s.metadata().roots().join();
            s.metadata().roots().join();
            s.withSideConnection(c -> 1L);
            s.withSideConnection(c -> 1L);
            assertEquals(new ConnectionCounter.Counts(1, 1, 1, 0, 0), ConnectionCounter.of("laterale-ruoli")
                    .minus(start));
        }
        assertEquals(0, ConnectionCounter.of("mai-visto").total());
    }

    @Test
    void ilConfrontoFinisceDopoAverResoLeConnessioni() throws Exception {
        Counting side = new Counting("rese", true);
        try (DatabaseSession s = session("rese", true, side)) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY, v VARCHAR(20))", ExecutionOptions.DEFAULT).join();
            for (int i = 0; i < 50; i++) {
                DataCompare.Source src = new DataCompare.Source(s, "SELECT id, v FROM t ORDER BY id");
                new DataCompare().run(src, src, java.util.List.of("ID")).join();
                // Prima il risultato arrivava mentre le connessioni erano ancora in prestito: il confronto
                // dopo, sotto carico, ne apriva altre (la causa dell'instabilità dei due test qui sotto).
                assertEquals(0, s.sideConnectionsLent(), "al risultato le connessioni sono già tornate");
            }
        }
    }

    @Test
    void ilConfrontoNellaStessaSessioneRiusaDueConnessioni() throws Exception {
        Counting side = new Counting("due", true);
        try (DatabaseSession s = session("due", true, side)) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY, v VARCHAR(20))", ExecutionOptions.DEFAULT).join();
            for (int i = 0; i < 5; i++) {
                DataCompare.Source src = new DataCompare.Source(s, "SELECT id, v FROM t ORDER BY id");
                new DataCompare().run(src, src, java.util.List.of("ID")).join();
            }
            assertEquals(2, side.opened.get(), "due connessioni insieme, aperte una volta sola");
            assertEquals(SideConnection.MAX_IDLE, s.sideConnectionsOpen());
        }
    }

    @Test
    void laLateraleOccupataNonFaAspettareUnaStima() throws Exception {
        Counting side = new Counting("occupata", true);
        try (SideConnection lateral = new SideConnection(side)) {
            try (SideConnection.Lease longWork = lateral.lease()) {
                assertEquals(1L, (long) lateral.use(c -> 1L), "la stima non aspetta la ricerca lunga");
                assertEquals(2, side.opened.get());
                assertFalse(longWork.connection().isClosed());
            }
            lateral.use(c -> 1L);
            try (SideConnection.Lease again = lateral.lease()) {
                assertFalse(again.connection().isClosed());
                assertEquals(2, side.opened.get(), "poi si riusano quelle aperte");
            }
        }
    }

    @Test
    void laLateraleNonVedeLaRigaNonConfermataDallEditor() throws Exception {
        Counting side = new Counting("isolata", true);
        try (DatabaseSession s = session("isolata", false, side)) {
            s.execute("CREATE TABLE t (id INT PRIMARY KEY, v VARCHAR(20))", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            s.execute("INSERT INTO t VALUES (1, 'nonconfermata')", ExecutionOptions.DEFAULT).join();
            assertTrue(s.hasOpenTransaction());
            // La ricerca nei dati e una lettura sulla laterale: la riga non c'è.
            assertTrue(new DataSearch(s).run(null, "PUBLIC", "nonconfermata", 10, hit -> {}).join().isEmpty());
            try (SideConnection.Lease lease = s.leaseSideConnection()) {
                assertEquals(0L, count(lease.connection(), "t"));
            }
            // L'editor invece la vede, nella sua transazione.
            var mine = (deer.client.db.ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM t",
                    ExecutionOptions.DEFAULT).join();
            assertEquals(1L, ((Number) mine.rows().getFirst().getFirst()).longValue());
            assertTrue(s.hasOpenTransaction(), "la laterale non ha chiuso la transazione dell'editor");
            s.commit().join();
            assertEquals(1, new DataSearch(s).run(null, "PUBLIC", "nonconfermata", 10, hit -> {}).join().size(),
                    "dopo il commit la stessa laterale la vede");
            assertEquals(1, side.opened.get());
        }
    }

    @Test
    void laLateraleTornaComeEraDopoUnaCopia() throws Exception {
        Counting side = new Counting("ripristino", true);
        try (SideConnection lateral = new SideConnection(side)) {
            Connection first;
            try (SideConnection.Lease lease = lateral.lease()) {
                first = lease.connection();
                first.setAutoCommit(false);
                try (Statement st = first.createStatement()) {
                    st.execute("CREATE TABLE IF NOT EXISTS r (id INT)");
                    first.commit();
                    st.execute("INSERT INTO r VALUES (1)");
                }
            }
            try (SideConnection.Lease lease = lateral.lease()) {
                assertTrue(lease.connection() == first, "la stessa connessione");
                assertTrue(lease.connection().getAutoCommit(), "l'auto-commit torna com'era");
                assertEquals(0L, count(lease.connection(), "r"), "la transazione lasciata aperta è annullata");
            }
        }
    }

    @Test
    void unaLateraleCadutaSiSostituisceAlProssimoUso() throws Exception {
        Counting side = new Counting("caduta", true);
        try (SideConnection lateral = new SideConnection(side)) {
            Connection first;
            try (SideConnection.Lease lease = lateral.lease()) {
                first = lease.connection();
            }
            first.close();
            try (SideConnection.Lease lease = lateral.lease()) {
                assertFalse(lease.connection().isClosed(), "una connessione chiusa non si presta");
                assertEquals(1L, count(lease.connection(), "INFORMATION_SCHEMA.USERS"));
            }
            assertEquals(2, side.opened.get());
            try (SideConnection.Lease lease = lateral.lease()) {
                lease.failed(new SQLException("rete", "08006"));
            }
            assertEquals(0, lateral.openCount(), "dopo un errore di connessione non si riusa");
        }
    }

    @Test
    void unaLateraleInPrestitoSiChiudeQuandoTornaDopoLaChiusura() throws Exception {
        Counting side = new Counting("prestito", true);
        SideConnection lateral = new SideConnection(side);
        SideConnection.Lease lease = lateral.lease();
        lateral.close();
        assertFalse(lease.connection().isClosed(), "chi la sta usando finisce");
        lease.close();
        assertTrue(lease.connection().isClosed());
        assertEquals(0, lateral.openCount());
        assertThrows(DatabaseException.class, lateral::lease);
    }

    @Test
    void conIlKeepAliveLaLateraleFermaRiceveLaQueryLeggera() throws Exception {
        AtomicInteger pings = new AtomicInteger();
        Counting side = new Counting("keepalive", true);
        ConnectionFactory.Opener counting = () -> {
            Connection real = side.open();
            return (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (method.getName().equals("createStatement")) {
                            pings.incrementAndGet();
                        }
                        try {
                            return method.invoke(real, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        };
        try (SideConnection lateral = new SideConnection(counting, () -> {}, Duration.ofSeconds(30),
                Duration.ofMillis(40), "SELECT 1")) {
            lateral.use(c -> 1L);
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (pings.get() < 3 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(pings.get() >= 3, "keep-alive ricevuti: " + pings.get());
            lateral.use(c -> 1L);
            assertEquals(1, side.opened.get(), "la connessione tenuta viva è la stessa");
        }
    }

    @Test
    void laLateraleUsaLoStessoIndirizzoELoStessoUtenteDellEditor(@org.junit.jupiter.api.io.TempDir
            java.nio.file.Path dir) throws Exception {
        // Come un profilo portato su un altro database: stesso id, indirizzo nuovo, sessione nuova.
        ConnectionFactory factory = new ConnectionFactory(PluginRegistry.load(),
                new deer.client.drivers.DriverLibrary(dir.resolve("drivers")));
        for (String file : java.util.List.of("primo.db", "secondo.db")) {
            ConnectionProfile p = new ConnectionProfile("laterale-spostata", "negozio", "sqlite", "", 0,
                    dir.resolve(file).toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
            try (DatabaseSession s = factory.open(p, null)) {
                s.execute("CREATE TABLE dove (nome TEXT)", ExecutionOptions.DEFAULT).join();
                s.execute("INSERT INTO dove VALUES ('" + file + "')", ExecutionOptions.DEFAULT).join();
                String editorUrl = s.onConnection(c -> c.getMetaData().getURL()).join();
                try (SideConnection.Lease lease = s.leaseSideConnection()) {
                    assertEquals(editorUrl, lease.connection().getMetaData().getURL());
                    assertTrue(editorUrl.contains(file), editorUrl);
                    try (Statement st = lease.connection().createStatement();
                            ResultSet rs = st.executeQuery("SELECT nome FROM dove")) {
                        assertTrue(rs.next());
                        assertEquals(file, rs.getString(1), "la laterale legge dal database dell'editor");
                    }
                }
            }
        }
    }
}
