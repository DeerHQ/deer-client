package deer.client.core.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class FxThreadGuardTest {
    private final List<String> calls = new ArrayList<>();

    @AfterEach
    void spegni() {
        FxThreadGuard.setMode(FxThreadGuard.Mode.OFF);
        FxThreadGuard.reset();
    }

    /** Una connessione finta che annota le chiamate e restituisce istruzioni e risultati finti. */
    private Connection finta() {
        ResultSet rs = fake(ResultSet.class, "ResultSet");
        Statement st = fake(Statement.class, "Statement", rs);
        PreparedStatement ps = fake(PreparedStatement.class, "PreparedStatement", rs);
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                (p, m, a) -> {
                    calls.add("Connection." + m.getName());
                    return switch (m.getName()) {
                        case "createStatement" -> st;
                        case "prepareStatement" -> ps;
                        case "getAutoCommit" -> true;
                        default -> null;
                    };
                });
    }

    private <T> T fake(Class<T> type, String name, Object... results) {
        return type.cast(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {type}, (p, m, a) -> {
            calls.add(name + "." + m.getName());
            for (Object r : results) {
                if (m.getReturnType().isInstance(r)) {
                    return r;
                }
            }
            return m.getReturnType() == boolean.class ? false : m.getReturnType() == int.class ? 0 : null;
        }));
    }

    private static <T> T sulThreadGrafico(Callable<T> work) throws Exception {
        ExecutorService fx = Executors.newSingleThreadExecutor(r -> new Thread(r, FxThreadGuard.FX_THREAD));
        try {
            Future<T> f = fx.submit(work);
            return f.get();
        } finally {
            fx.shutdownNow();
        }
    }

    @Test
    void spenta_non_avvolge_la_connessione() {
        FxThreadGuard.setMode(FxThreadGuard.Mode.OFF);
        Connection c = finta();
        assertSame(c, FxThreadGuard.wrap(c));
    }

    @Test
    void fuori_dal_thread_grafico_le_chiamate_passano_senza_annotazioni() throws Exception {
        FxThreadGuard.setMode(FxThreadGuard.Mode.FAIL);
        Connection c = FxThreadGuard.wrap(finta());
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT 1")) {
            rs.next();
        }
        assertTrue(FxThreadGuard.violations().isEmpty());
        assertEquals(List.of("Connection.createStatement", "Statement.executeQuery", "ResultSet.next",
                "ResultSet.close", "Statement.close"), calls);
    }

    @Test
    void annota_le_chiamate_dal_thread_grafico_anche_su_istruzioni_e_risultati() throws Exception {
        FxThreadGuard.setMode(FxThreadGuard.Mode.RECORD);
        Connection c = FxThreadGuard.wrap(finta());
        Statement st = c.createStatement();
        sulThreadGrafico(() -> {
            c.getAutoCommit();
            st.executeQuery("SELECT 1").next();
            return null;
        });
        List<String> seen = FxThreadGuard.violations().stream().map(FxThreadGuard.Violation::call).toList();
        assertEquals(List.of("Connection.getAutoCommit", "Statement.executeQuery", "ResultSet.next"), seen);
        assertTrue(FxThreadGuard.violations().getFirst().where().contains("FxThreadGuardTest"),
                FxThreadGuard.violations().getFirst().where());
    }

    @Test
    void in_modo_fail_la_chiamata_dal_thread_grafico_si_rifiuta() {
        FxThreadGuard.setMode(FxThreadGuard.Mode.FAIL);
        Connection c = FxThreadGuard.wrap(finta());
        Exception e = assertThrows(Exception.class, () -> sulThreadGrafico(() -> c.prepareStatement("SELECT 1")));
        assertTrue(e.getCause() instanceof SQLException, String.valueOf(e.getCause()));
        assertTrue(calls.isEmpty(), "il driver non deve essere chiamato: " + calls);
    }

    @Test
    void getConnection_di_un_istruzione_rende_la_connessione_avvolta() throws Exception {
        FxThreadGuard.setMode(FxThreadGuard.Mode.RECORD);
        Connection c = FxThreadGuard.wrap(finta());
        Statement st = c.createStatement();
        assertTrue(FxThreadGuard.isGuarded(st));
        assertSame(c, st.getConnection());
        assertSame(c, FxThreadGuard.wrap(c));
    }

    @Test
    void il_modo_si_legge_dalla_proprieta() {
        assertEquals(FxThreadGuard.Mode.OFF, FxThreadGuard.Mode.parse(null));
        assertEquals(FxThreadGuard.Mode.OFF, FxThreadGuard.Mode.parse("boh"));
        assertEquals(FxThreadGuard.Mode.RECORD, FxThreadGuard.Mode.parse("record"));
        assertEquals(FxThreadGuard.Mode.RECORD, FxThreadGuard.Mode.parse(" ON "));
        assertEquals(FxThreadGuard.Mode.FAIL, FxThreadGuard.Mode.parse("fail"));
    }
}
