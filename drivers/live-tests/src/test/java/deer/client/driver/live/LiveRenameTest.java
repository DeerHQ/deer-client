package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Rinomina…» lascia il nome scritto anche se la collation del database non ha quei caratteri. */
@Tag(LiveEngine.TAG)
class LiveRenameTest {
    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void iNomiUnicodeRestanoQuelliScritti() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "sp_rename è di SQL Server");
        String table = "dc_rinomina_東京";
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            exec(s, "CREATE TABLE dbo.dc_rinomina (id int, INDEX dc_rinomina_ix (id))");
            try {
                exec(s, p.renameSql(engine.node(MetaKind.TABLE, "dc_rinomina"), table));
                exec(s, p.renameColumnSql(engine.node(MetaKind.TABLE, table), "id", "番号"));
                exec(s, p.renameSql(new MetaNode(MetaKind.INDEX, "dc_rinomina_ix", null, "dbo", table, null, "", false),
                        "索引"));
                assertEquals(List.of(List.of(table, "番号", "索引")), LiveEngine.rows(s, "SELECT t.name, c.name, i.name "
                        + "FROM sys.tables t JOIN sys.columns c ON c.object_id = t.object_id "
                        + "JOIN sys.indexes i ON i.object_id = t.object_id AND i.name IS NOT NULL "
                        + "WHERE t.name LIKE N'dc[_]rinomina%'"));
            } finally {
                for (String name : List.of("dc_rinomina", table, "dc_rinomina_??")) {
                    LiveEngine.attempt(s, "DROP TABLE IF EXISTS dbo.[" + name + "]");
                }
            }
        }
    }
}
