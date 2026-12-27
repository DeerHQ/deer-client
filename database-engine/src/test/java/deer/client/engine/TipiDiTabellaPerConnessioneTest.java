package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.driver.h2.H2Plugin;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * I tipi di tabella del driver si leggono una volta per connessione, non a
 * ogni cartella aperta nel navigator: su Oracle e Trino ogni lettura
 * è una query.
 */
class TipiDiTabellaPerConnessioneTest {

    private static Object invoke(Object target, java.lang.reflect.Method m, Object[] args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /** Una connessione H2 in memoria che conta le chiamate a {@code getTableTypes}. */
    private static Connection counting(String db, AtomicInteger calls) throws SQLException {
        Connection real = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "");
        DatabaseMetaData realMd = real.getMetaData();
        InvocationHandler mdHandler = (p, m, args) -> {
            if (m.getName().equals("getTableTypes")) {
                calls.incrementAndGet();
            }
            return invoke(realMd, m, args);
        };
        DatabaseMetaData md = (DatabaseMetaData) Proxy.newProxyInstance(
                TipiDiTabellaPerConnessioneTest.class.getClassLoader(), new Class<?>[] {DatabaseMetaData.class},
                mdHandler);
        return (Connection) Proxy.newProxyInstance(TipiDiTabellaPerConnessioneTest.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (p, m, args) -> m.getName().equals("getMetaData") ? md : invoke(real, m, args));
    }

    private static MetaNode folder(MetaKind contents) {
        return MetaNode.folder(contents, contents.name(), "TIPI", "PUBLIC", null);
    }

    @Test
    void lePiuCartelleApertePorganoUnaSolaLetturaDeiTipi() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (Connection setup = DriverManager.getConnection("jdbc:h2:mem:tipi;DB_CLOSE_DELAY=-1", "sa", "")) {
            setup.createStatement().execute("CREATE TABLE t (x INT)");
            setup.createStatement().execute("CREATE VIEW v AS SELECT x FROM t");
            try (var service = new MetadataService(new H2Plugin(), () -> {
                try {
                    return counting("tipi", calls);
                } catch (SQLException e) {
                    throw new deer.client.db.DatabaseException(e.getMessage(), e);
                }
            })) {
                List<MetaNode> tables = service.children(folder(MetaKind.TABLE)).join();
                List<MetaNode> views = service.children(folder(MetaKind.VIEW)).join();
                service.children(folder(MetaKind.TABLE)).join();
                service.children(folder(MetaKind.VIEW)).join();
                assertTrue(tables.stream().anyMatch(n -> n.name().equals("T")), tables.toString());
                assertTrue(views.stream().anyMatch(n -> n.name().equals("V")), views.toString());
                assertEquals(1, calls.get(), "quattro cartelle, una lettura dei tipi");
            }
        }
    }

    @Test
    void iTipiFinisconoNellaCartellaGiusta() {
        List<String> declared = List.of("BASE TABLE", "VIEW", "MATERIALIZED VIEW", "SYSTEM TABLE", "SYNONYM");
        assertEquals(Set.of("BASE TABLE", "SYSTEM TABLE"), MetadataService.tableTypes(declared, MetaKind.TABLE));
        assertEquals(Set.of("VIEW", "MATERIALIZED VIEW"), MetadataService.tableTypes(declared, MetaKind.VIEW));
    }

    /**
     * Le viste materializzate con una cartella loro non stanno anche tra le altre, nemmeno se il
     * driver, come quello di Oracle, non le distingue: qui lo dice la cartella, con {@code V} e {@code T}.
     */
    @Test
    void unaVistaMaterializzataConLaSuaCartellaStaSoloLi() throws Exception {
        try (Connection setup = DriverManager.getConnection("jdbc:h2:mem:mat;DB_CLOSE_DELAY=-1", "sa", "")) {
            setup.createStatement().execute("CREATE TABLE t (x INT)");
            setup.createStatement().execute("CREATE TABLE altra (x INT)");
            setup.createStatement().execute("CREATE VIEW v AS SELECT x FROM t");
            setup.createStatement().execute("CREATE VIEW w AS SELECT x FROM t");
            H2Plugin real = new H2Plugin();
            var folders = List.of(new deer.client.db.ObjectFolder(MetaKind.MATERIALIZED_VIEW,
                    deer.client.db.DbText.MATERIALIZED_VIEWS.text(),
                    "SELECT table_name FROM information_schema.tables WHERE table_schema = ? AND table_name IN ('V', 'T')"));
            var plugin = (deer.client.db.DatabasePlugin) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {deer.client.db.DatabasePlugin.class},
                    (p, m, args) -> m.getName().equals("extraFolders") ? folders : invoke(real, m, args));
            try (var service = new MetadataService(plugin, () -> {
                try {
                    return DriverManager.getConnection("jdbc:h2:mem:mat", "sa", "");
                } catch (SQLException e) {
                    throw new deer.client.db.DatabaseException(e.getMessage(), e);
                }
            })) {
                assertEquals(List.of("ALTRA"), service.children(MetaNode.folder(MetaKind.TABLE, "Tabelle", "MAT",
                        "PUBLIC", null)).join().stream().map(MetaNode::name).toList());
                assertEquals(List.of("W"), service.children(MetaNode.folder(MetaKind.VIEW, "Viste", "MAT",
                        "PUBLIC", null)).join().stream().map(MetaNode::name).toList());
            }
        }
    }
}
