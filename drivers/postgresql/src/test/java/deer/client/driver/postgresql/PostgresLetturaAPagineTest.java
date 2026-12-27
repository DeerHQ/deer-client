package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.FetchStrategy;
import deer.client.db.FetchStrategy.ServerCursors;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

/** Come PostgreSQL legge le righe di un risultato a pagine. */
class PostgresLetturaAPagineTest {
    private final FetchStrategy strategy = new PostgresPlugin().fetchStrategy();

    @Test
    void laPrimaPaginaArrivaConUnViaggioEIViaggiDopoCrescono() {
        assertEquals(201, strategy.initialFetchSize(200), "una pagina e la riga che dice se ce ne sono altre");
        int max = strategy.maxFetchSize(200, 500);
        assertEquals(2000, max);
        assertEquals(402, strategy.nextFetchSize(200, 201, max));
        assertEquals(2000, strategy.nextFetchSize(200, 1608, max));
        assertEquals(500, strategy.streamFetchSize(500), "l'esportazione usa la scelta dell'utente");
    }

    @Test
    void cursoriLatoServer() {
        assertEquals(ServerCursors.WITHOUT_AUTOCOMMIT, strategy.serverCursors());
        assertFalse(strategy.serverCursors().active(true), "con l'auto-commit acceso");
        assertTrue(strategy.serverCursors().active(false), "con l'auto-commit spento");
    }

    @Test
    void nessunaProprietaDelDriverInPiu() {
        assertTrue(strategy.driverProperties().isEmpty(), strategy.driverProperties().toString());
    }

    @Test
    void laTransazioneDiLetturaEraSoloPerIlPostgresqlVero() {
        assertTrue(PostgresPlugin.isPostgres("PostgreSQL 17.6 (Debian 17.6-1.pgdg13+1) on x86_64-pc-linux-gnu"));
        assertFalse(PostgresPlugin.isPostgres("CockroachDB CCL v26.4.2"));
        assertFalse(PostgresPlugin.isPostgres("PostgreSQL 8.0.2 on i686-pc-linux-gnu, Redshift 1.0.1"));
        assertFalse(PostgresPlugin.isPostgres("PostgreSQL 9.4.26 (Greenplum Database 6.0.0)"));
        assertFalse(PostgresPlugin.isPostgres("PostgreSQL 11.2-YB-2.25.0.0-b0"));
        assertFalse(PostgresPlugin.isPostgres(null));
    }

    @Test
    void soloIlRifiutoDelPoolerFaRinunciareAllaTransazioneDiLettura() {
        PostgresPlugin plugin = new PostgresPlugin();
        assertTrue(plugin.refusedReadTransaction(new SQLException(
                "FATAL: transaction blocks not allowed in statement pooling mode", "08P01")));
        assertFalse(plugin.refusedReadTransaction(new SQLException("connessione caduta", "08006")));
    }

    @Test
    void unPianoParalleloOUnaPaginaSolaSiLeggonoComeSempre() {
        String serial = "[ { \"Plan\": { \"Node Type\": \"Index Scan\", \"Plan Rows\": 100000, "
                + "\"Plan Width\": 400 } } ]";
        assertTrue(PostgresPlugin.worthReadingInBlocks(serial, 200));
        assertFalse(PostgresPlugin.worthReadingInBlocks(serial.replace("100000", "200"), 200));
        assertFalse(PostgresPlugin.worthReadingInBlocks(serial.replace("100000", "1000"), 200),
                "poche righe: a blocchi costerebbe solo viaggi");
        for (String node : new String[] {"Gather", "Gather Merge"}) {
            String parallel = "[ { \"Plan\": { \"Node Type\": \"Limit\", \"Plan Rows\": 5000, \"Plans\": [ "
                    + "{ \"Node Type\": \"" + node + "\", \"Plan Rows\": 5000 } ], \"Plan Width\": 40000 } } ]";
            assertFalse(PostgresPlugin.worthReadingInBlocks(parallel, 200), node);
        }
        assertFalse(PostgresPlugin.worthReadingInBlocks("[]", 200), "senza stima, nel dubbio come sempre");
        assertFalse(PostgresPlugin.worthReadingInBlocks(null, 200));
    }

    @Test
    void sottoITrentaDueMiBStimatiSiLeggeComeSempre() {
        assertEquals(32L * 1024 * 1024, PostgresPlugin.BLOCKS_FROM_BYTES);
        String plan = "[ { \"Plan\": { \"Node Type\": \"Seq Scan\", \"Plan Rows\": 32768, \"Plan Width\": 1024 } } ]";
        assertTrue(PostgresPlugin.worthReadingInBlocks(plan, 200), "32 MiB esatti");
        assertFalse(PostgresPlugin.worthReadingInBlocks(plan.replace("32768", "32767"), 200));
    }

    @Test
    void suUnaReplicaNonSiApreMaiLaTransazioneDiLettura() throws Exception {
        PostgresPlugin plugin = new PostgresPlugin();
        assertTrue(plugin.readsInOwnTransaction(server(false, null)), "sul primario sì");
        assertFalse(plugin.readsInOwnTransaction(server(true, null)), "su una replica no");
        assertFalse(plugin.readsInOwnTransaction(server(false, "42883")), "senza pg_is_in_recovery, no");
        assertThrows(SQLException.class, () -> plugin.readsInOwnTransaction(server(false, "08006")),
                "un altro errore non si tiene in memoria come risposta");
    }

    /** Un server finto che risponde alla domanda fatta una volta per connessione. */
    private static Connection server(boolean replica, String errorState) {
        ResultSet row = fake(ResultSet.class, (method, args) -> switch (method) {
            case "next" -> true;
            case "getString" -> (int) args[0] == 1 ? "PostgreSQL 17.6 on x86_64-pc-linux-gnu" : "0";
            case "getBoolean" -> replica;
            default -> null;
        });
        Statement statement = fake(Statement.class, (method, args) -> {
            if (!method.equals("executeQuery")) {
                return null;
            }
            assertTrue(((String) args[0]).contains("pg_catalog.pg_is_in_recovery()"), (String) args[0]);
            if (errorState != null) {
                throw new SQLException("per prova", errorState);
            }
            return row;
        });
        return fake(Connection.class, (method, args) -> switch (method) {
            case "createStatement" -> statement;
            case "isWrapperFor" -> false;
            default -> null;
        });
    }

    @FunctionalInterface
    private interface Answer {
        Object to(String method, Object[] args) throws SQLException;
    }

    private static <T> T fake(Class<T> type, Answer answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> answer.to(method.getName(), args)));
    }

    @Test
    void unTempoLimiteBreveDelleTransazioniLasciaIlPercorsoDiSempre() {
        assertTrue(PostgresPlugin.longEnough(null, 600_000), "il server non ha l'impostazione");
        assertTrue(PostgresPlugin.longEnough("0", 600_000));
        assertTrue(PostgresPlugin.longEnough("600000", 600_000));
        assertFalse(PostgresPlugin.longEnough("599999", 600_000));
    }

    @Test
    void conUnDubbioSuQuanteIstruzioniSonoNonSiChiedeIlPiano() {
        assertEquals("EXPLAIN (FORMAT JSON) SELECT * FROM t", PostgresPlugin.explainOf(" SELECT * FROM t; "));
        assertEquals(null, PostgresPlugin.explainOf("SELECT * FROM t WHERE a = ';'"));
        assertEquals(null, PostgresPlugin.explainOf("SELECT * FROM t WHERE a = 'x\\' OR b = '; DROP TABLE t'"));
    }

    @Test
    void cockroachNonApreMaiUnPortale() {
        FetchStrategy cockroach = new CockroachPlugin().fetchStrategy();
        assertEquals(0, cockroach.initialFetchSize(200), "0: pgJDBC legge tutto, senza portale");
        assertEquals(0, cockroach.nextFetchSize(200, 0, cockroach.maxFetchSize(200, 500)));
        assertEquals(0, cockroach.streamFetchSize(500), "anche l'esportazione, che legge i metadati a metà");
        assertEquals(ServerCursors.NEVER, cockroach.serverCursors());
        assertTrue(cockroach.driverProperties().isEmpty());
    }
}
