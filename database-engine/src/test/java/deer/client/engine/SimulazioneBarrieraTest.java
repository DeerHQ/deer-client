package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.SimulationMode;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * La barriera della simulazione: con la simulazione accesa per una
 * connessione, nessuna istruzione arriva al database, nemmeno una lettura,
 * e il database resta com'era. Le altre connessioni non cambiano.
 */
class SimulazioneBarrieraTest {

    @AfterEach
    void spegni() {
        SimulationMode.reset();
    }

    /** Un driver finto: ogni chiamata si registra, e ognuna che porterebbe SQL al server fa fallire la prova. */
    private static Connection finta(List<String> chiamate) {
        return (Connection) Proxy.newProxyInstance(SimulazioneBarrieraTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    chiamate.add(method.getName());
                    throw new AssertionError("il driver finto ha ricevuto " + method.getName());
                });
    }

    @Test
    void conLaSimulazioneAccesaIlDriverNonRiceveNessunaIstruzione() {
        List<String> chiamate = new ArrayList<>();
        Connection c = SimulationBarrier.wrap(finta(chiamate), "p1");
        SimulationMode.set("p1", true);
        for (var call : List.<SqlCall>of(c::createStatement, () -> c.prepareStatement("DROP TABLE t"),
                () -> c.prepareStatement("TRUNCATE TABLE t"), () -> c.prepareCall("CALL p()"),
                () -> c.createStatement(1003, 1007), () -> {
                    c.commit();
                    return null;
                })) {
            SQLException e = assertThrows(SQLException.class, call::run);
            assertInstanceOf(SimulationBarrier.Refused.class, e.getCause());
            assertTrue(e.getMessage().contains("Simulazione"), e.getMessage());
        }
        assertEquals(List.of(), chiamate, "nessuna chiamata è arrivata al driver");
    }

    @Test
    void laSimulazioneDiUnAltroProfiloNonFermaQuesto() {
        List<String> chiamate = new ArrayList<>();
        Connection c = SimulationBarrier.wrap(finta(chiamate), "p1");
        SimulationMode.set("p2", true);
        assertThrows(AssertionError.class, c::createStatement);
        assertEquals(List.of("createStatement"), chiamate);
    }

    @FunctionalInterface
    private interface SqlCall {
        Object run() throws SQLException;
    }

    private static ConnectionProfile sqlite(Path file) {
        return new ConnectionProfile("sim", "prova", "sqlite", "", 0, file.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
    }

    private static long count(DatabaseSession s, String sql) {
        var r = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    private static void rifiutata(CompletableFuture<?> f) {
        CompletionException e = assertThrows(CompletionException.class, f::join);
        Throwable cause = e.getCause();
        while (cause != null && !(cause instanceof SimulationMode.Refusal)) {
            cause = cause.getCause();
        }
        assertTrue(cause instanceof SimulationMode.Refusal, "rifiuto della simulazione atteso: " + e.getCause());
    }

    @Test
    void inSimulazioneLaSessioneNonEsegueNullaEIlDatabaseNonCambia(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(sqlite(dir.resolve("a.db")), null)) {
            s.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, v INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1, 10), (2, 20)", ExecutionOptions.DEFAULT).join();
            // Le statistiche del catalogo, per la stima delle righe.
            s.execute("ANALYZE", ExecutionOptions.DEFAULT.confirm()).join();
            SimulationMode.set("sim", true);
            ExecutionOptions yes = ExecutionOptions.DEFAULT.confirm();
            rifiutata(s.execute("SELECT * FROM t", yes));
            rifiutata(s.execute("DROP TABLE t", yes));
            rifiutata(s.execute("DELETE FROM t", yes));
            rifiutata(s.execute("CREATE TABLE u (a INTEGER)", yes));
            rifiutata(s.executeHeld("UPDATE t SET v = 0", yes));
            rifiutata(s.apply(List.of(new BoundStatement("UPDATE t SET v = ? WHERE id = ?", List.of(0, 1))), yes));
            MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
            rifiutata(s.insertBatch(t, List.of("id", "v"), List.<List<Object>>of(List.of(3, 30)).iterator(), 10,
                    yes));
            rifiutata(s.metadata().readOnlyQuery("SELECT * FROM t", 10));
            rifiutata(s.ping().thenCompose(v -> s.execute("SELECT 1", yes)));
            // Lo schema si legge ancora dalla connessione dei metadati: serve al modello.
            assertFalse(s.metadata().tableInfo(t).join().columns().isEmpty());
            // Anche la stima delle righe: dalle statistiche, sulla connessione dei metadati, senza contare.
            assertEquals(java.util.OptionalLong.of(2), s.metadata().read((connection, plugin) -> plugin
                    .estimateTableRows(connection, t)).join());
            rifiutata(s.execute("SELECT COUNT(*) FROM t", yes));
            SimulationMode.set("sim", false);
            assertEquals(30, count(s, "SELECT SUM(v) FROM t"), "niente è cambiato");
            assertEquals(0, count(s, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'u'"));
        }
    }
}
