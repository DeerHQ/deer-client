package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** Le istruzioni del navigator nel dialetto di SQL Server. */
class SqlServerOggettiTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void rinominaConSpRenameESalvaConCreateOrAlter() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "ordini", null, "dbo", null, null, "", false);
        assertEquals("EXEC sp_rename N'dbo.ordini', N'vendite';", plugin.renameSql(t, "vendite"));
        assertEquals("EXEC sp_rename N'dbo.ordini.ix', N'iy', 'INDEX';", plugin.renameSql(new MetaNode(MetaKind.INDEX,
                "ix", null, "dbo", "ordini", null, "", true), "iy"));
        assertFalse(plugin.supportsDropCascade());
        assertEquals("DROP TABLE [dbo].[ordini];", plugin.dropSql(t, true));
        assertEquals("CREATE OR ALTER VIEW v AS SELECT 1", plugin.replaceSourceSql(new MetaNode(MetaKind.VIEW, "v",
                null, "dbo", null, null, "", false), "CREATE VIEW v AS SELECT 1"));
    }
}
