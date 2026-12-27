package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Modifica struttura» su SQL Server: valore predefinito, chiave primaria e commenti. */
@Tag(LiveEngine.TAG)
class LiveSqlServerAlterTest {
    private static final String SCHEMA = "controlli qa]";

    private static void run(DatabaseSession s, String sql) {
        ScriptRunner.statements(sql, s.plugin().flavor())
                .forEach(one -> s.execute(one, ExecutionOptions.DEFAULT.confirm()).join());
    }

    @Test
    void predefinitoChiaveECommentiSiCambiano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Le proprietà estese sono di SQL Server");
        MetaNode table = new MetaNode(MetaKind.TABLE, "app'unti", null, SCHEMA, null, null, "", false);
        MetaNode view = new MetaNode(MetaKind.VIEW, "vista", null, SCHEMA, null, null, "", false);
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            String t = p.qualified(table);
            String schema = p.quoteIdentifier(SCHEMA);
            run(s, "DROP VIEW IF EXISTS " + p.qualified(view) + "; DROP TABLE IF EXISTS " + t + "; DROP SCHEMA IF EXISTS "
                    + schema);
            run(s, "CREATE SCHEMA " + schema);
            try {
                run(s, "CREATE TABLE " + t + " (matricola nvarchar(50) NOT NULL PRIMARY KEY, osservazione nvarchar(90) "
                        + "CONSTRAINT [d]]f] DEFAULT N'nuovo ordine' NOT NULL); INSERT INTO " + t
                        + " (matricola) VALUES ('00001'), ('00002')");
                run(s, "CREATE VIEW " + p.qualified(view) + " AS SELECT 1 AS uno");

                run(s, p.setDefaultSql(table, column("N'aggiornato'")));
                assertEquals("(N'aggiornato')", info(s, table).column("osservazione").orElseThrow().defaultValue());
                run(s, p.setDefaultSql(table, column(null)));
                assertEquals(null, info(s, table).column("osservazione").orElseThrow().defaultValue());
                run(s, p.setDefaultSql(table, column(null)));

                run(s, p.dropPrimaryKeySql(table, null));
                run(s, p.addPrimaryKeySql(table, List.of("matricola", "osservazione")));
                assertEquals(List.of("matricola", "osservazione"), info(s, table).primaryKey());

                for (String text : List.of("l'elenco 漢字", "cambiato", "")) {
                    run(s, p.commentSql(table, text).orElseThrow());
                    run(s, p.columnCommentSql(table, "osservazione", text).orElseThrow());
                    run(s, p.commentSql(view, text).orElseThrow());
                    assertEquals(text, info(s, table).comment());
                    assertEquals(text, info(s, table).column("osservazione").orElseThrow().comment());
                    assertEquals("", info(s, table).column("matricola").orElseThrow().comment());
                    assertEquals(text, info(s, view).comment());
                }

                run(s, p.commentSql(table, "tabella").orElseThrow());
                run(s, p.columnCommentSql(table, "matricola", "colonna").orElseThrow());
                String ddl = s.metadata().ddl(table).join();
                run(s, "DROP TABLE " + t);
                run(s, ddl);
                TableInfo again = info(s, table);
                assertEquals("tabella", again.comment(), ddl);
                assertEquals("colonna", again.column("matricola").orElseThrow().comment(), ddl);
                assertTrue(s.metadata().schemaModel(null, SCHEMA).join().stream()
                        .anyMatch(m -> m.comment().equals("tabella")), "lo schema intero non ha i commenti");
            } finally {
                run(s, "DROP VIEW IF EXISTS " + p.qualified(view) + "; DROP TABLE IF EXISTS " + t
                        + "; DROP SCHEMA IF EXISTS " + schema);
            }

            // Senza lo schema nel nome lo sceglie il server.
            MetaNode bare = new MetaNode(MetaKind.TABLE, "dc_senza_schema", null, null, null, null, "", false);
            run(s, "DROP TABLE IF EXISTS dc_senza_schema; CREATE TABLE dc_senza_schema (id int)");
            run(s, p.commentSql(bare, "sola").orElseThrow());
            assertEquals("sola", info(s, engine.node(MetaKind.TABLE, "dc_senza_schema")).comment());
            run(s, "DROP TABLE dc_senza_schema");
        }
    }

    private static TableInfo info(DatabaseSession s, MetaNode table) throws Exception {
        return s.metadata().tableInfo(table).join();
    }

    private static ColumnDef column(String def) {
        return new ColumnDef("osservazione", "nvarchar(90)", Types.NVARCHAR, 0, 0, false, def, false, "", 2);
    }
}
