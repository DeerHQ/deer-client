package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le manutenzioni di DuckDB, eseguite davvero su un file. */
class DuckDbAmministrazioneTest {

    @BeforeEach
    void soloDoveDuckDbHaLaLibreriaNativa() {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
    }

    @Test
    void ogniManutenzioneGiraSuUnFileVero(@TempDir Path dir) throws Exception {
        AdminDialect admin = new DuckDbPlugin().admin();
        MetaNode table = new MetaNode(MetaKind.TABLE, "t", null, "main", null, null, "", false);
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + dir.resolve("a.duckdb"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t (id INTEGER, v VARCHAR)");
            st.execute("INSERT INTO t VALUES (1, 'a'), (2, 'b')");
            for (MaintenanceScope scope : List.of(MaintenanceScope.DATABASE, MaintenanceScope.TABLE)) {
                List<MaintenanceTask> tasks = admin.maintenanceTasks(scope);
                assertFalse(tasks.isEmpty(), scope.toString());
                for (MaintenanceTask t : tasks) {
                    for (Set<String> options : List.of(Set.<String>of(), Set.copyOf(t.options()))) {
                        for (String sql : admin.maintenanceSql(t, options, scope == MaintenanceScope.TABLE ? table
                                : null)) {
                            st.execute(sql.substring(0, sql.length() - 1));
                        }
                    }
                }
            }
        }
    }
}
