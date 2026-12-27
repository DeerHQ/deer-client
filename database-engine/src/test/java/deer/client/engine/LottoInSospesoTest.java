package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.sql.SqlFlavor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/**
 * Un lotto con più risultati, letto con l'output del server acceso, dà i risultati e resta nella transazione,
 * anche quando la lettura si ferma dopo che il server lo ha eseguito.
 */
class LottoInSospesoTest {

    private static final String BATCH = "DECLARE @a INT = 3; SELECT @a; UPDATE t SET n = n + 1; SELECT @a";

    /** Un plugin su H2 in memoria con il dialetto di SQL Server, dove un lotto può dare più risultati. */
    private static final class BatchPlugin implements DatabasePlugin {
        @Override
        public String id() {
            return "lotto";
        }

        @Override
        public String displayName() {
            return "Lotto";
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
            return SqlFlavor.SQLSERVER;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("org.h2.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:h2:mem:lotto";
        }
    }

    /**
     * Una connessione H2 le cui istruzioni rispondono al lotto come il driver: una riga, un conteggio, poi
     * niente; {@code failAfterFirst} fa fallire la richiesta del secondo risultato.
     */
    private static Connection scripted(Connection real, boolean failAfterFirst) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("createStatement") && args == null) {
                        return batchStatement(real.createStatement(), failAfterFirst);
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static Statement batchStatement(Statement real, boolean failAfterFirst) {
        int[] step = {0};
        ResultSet[] rows = {null};
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[] {Statement.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "execute" -> {
                            rows[0] = real.executeQuery("SELECT 3");
                            return true;
                        }
                        case "getResultSet" -> {
                            return step[0] == 0 ? rows[0] : null;
                        }
                        case "getMoreResults" -> {
                            step[0]++;
                            if (failAfterFirst) {
                                throw new SQLException("divisione per zero");
                            }
                            return false;
                        }
                        case "getLargeUpdateCount" -> {
                            return step[0] == 1 ? 1L : -1L;
                        }
                        default -> {
                            try {
                                return method.invoke(real, args);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                        }
                    }
                });
    }

    private static DatabaseSession session(String name, boolean failAfterFirst) throws SQLException {
        ConnectionProfile p = new ConnectionProfile("l", "lotto", "lotto", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
        Connection c = scripted(DriverManager.getConnection("jdbc:h2:mem:" + name, "sa", ""), failAfterFirst);
        return new DatabaseSession(p, new BatchPlugin(), c, () -> {
            throw new AssertionError("nessuna riapertura");
        });
    }

    private static ExecutionOptions withOutput() {
        return ExecutionOptions.DEFAULT.confirm().withServerOutput(messages -> {});
    }

    @Test
    void iRisultatiArrivanoELaModificaRestaInSospeso() throws Exception {
        try (DatabaseSession s = session("lotto_riuscito", false)) {
            s.setAutoCommit(false).join();
            var result = assertInstanceOf(ExecutionResult.Rows.class, s.execute(BATCH, withOutput()).join());
            assertEquals(1, result.following().size());
            assertTrue(s.transactionPending());
            assertEquals(List.of(BATCH), s.transactionLog());
        }
    }

    @Test
    void unErroreDopoIlPrimoRisultatoNonPerdeLaTransazione() throws Exception {
        try (DatabaseSession s = session("lotto_fallito", true)) {
            s.setAutoCommit(false).join();
            assertThrows(CompletionException.class, () -> s.execute(BATCH, withOutput()).join());
            assertTrue(s.transactionPending());
            assertEquals(List.of(BATCH), s.transactionLog());
            s.rollback().join();
            assertFalse(s.transactionPending());
        }
    }

    @Test
    void unLottoTenutoInSospesoCheFallisceLasciaLaSessioneComEra() throws Exception {
        try (DatabaseSession s = session("lotto_tenuto", true)) {
            s.setAutoCommit(false).join();
            assertThrows(CompletionException.class, () -> s.executeHeld(BATCH, withOutput()).join());
            assertFalse(s.hasHeldChange());
            assertFalse(s.transactionPending());
            assertEquals(List.of(), s.transactionLog());
        }
    }
}
