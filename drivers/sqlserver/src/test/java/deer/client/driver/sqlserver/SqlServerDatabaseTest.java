package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.DatabaseManagement;
import deer.client.db.admin.DatabaseManagement.Action;
import deer.client.db.admin.DatabaseManagement.Change;
import deer.client.db.admin.DatabaseManagement.Database;
import deer.client.db.admin.DatabaseManagement.Setting;
import deer.client.db.admin.DatabaseManagement.State;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerDatabaseTest {
    private final DatabaseManagement databases = new SqlServerPlugin().admin().management().orElseThrow();
    private static final Database DB = new Database("a]b", "ONLINE", "MULTI_USER", "FULL", "", "", false);

    private static List<String> sql(List<AdminStatement> statements) {
        return statements.stream().map(AdminStatement::sql).toList();
    }

    @Test
    void ilCambioDelModelloDiRecuperoHaIlComandoInverso() {
        Change c = databases.alter("a]b", new Setting("RECOVERY", "FULL", "FULL", List.of(), true, false,
                State.APPLIED), "SIMPLE");
        assertEquals(List.of("USE [master]", "ALTER DATABASE [a]]b] SET RECOVERY SIMPLE"), sql(c.statements()));
        assertEquals(List.of("USE [master]", "ALTER DATABASE [a]]b] SET RECOVERY FULL"), sql(c.inverse()));
    }

    @Test
    void eliminareNonHaInversoEScollegareSiRiaggancia() {
        assertTrue(databases.act(Action.DROP, DB, null, List.of()).inverse().isEmpty());
        Change detach = databases.act(Action.DETACH, DB, null, List.of("/dati/a.mdf"));
        assertTrue(sql(detach.inverse()).getLast().endsWith("ON (FILENAME = N'/dati/a.mdf') FOR ATTACH"),
                sql(detach.inverse()).toString());
    }
}
