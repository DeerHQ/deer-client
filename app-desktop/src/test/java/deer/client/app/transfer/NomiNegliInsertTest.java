package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.PluginRegistry;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Dove due colonne che cambiano solo per le maiuscole sono la stessa, e dove no. */
class NomiNegliInsertTest {
    private static DatabasePlugin plugin(String id) {
        return PluginRegistry.load().byId(id).orElseThrow();
    }

    @Test
    void ogniMotoreDiceSeDistingueLeMaiuscole() {
        for (String id : List.of("sqlite", "mysql", "mariadb", "sqlserver", "duckdb", "trino")) {
            assertFalse(plugin(id).namesDifferByCase(), id);
        }
        for (String id : List.of("postgresql", "oracle", "snowflake", "clickhouse", "h2")) {
            assertTrue(plugin(id).namesDifferByCase(), id);
        }
    }

    @Test
    void leColonneDiUnaTabellaTengonoIlLoroNome() {
        MetaNode table = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
        for (String id : List.of("sqlite", "h2", "generic")) {
            ExportOptions options = ExportTask.tableOptions(ExportOptions.defaults(), plugin(id), table,
                    ExportFormat.SQL_INSERT);
            assertEquals(true, options.caseSensitiveNames(), id);
        }
    }
}
