package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Nell'albero una tabella di storia dice di quale tabella è la storia. */
@Tag(LiveEngine.TAG)
class LiveSqlServerHistoryNoteTest {
    @Test
    void laTabellaDiStoriaNominaLaSua() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "le tabelle con storia sono di SQL Server");
        try (DatabaseSession s = engine.open()) {
            drop(s);
            try {
                LiveEngine.attempt(s, "CREATE TABLE dbo.dc_nota (id int PRIMARY KEY, "
                        + "da datetime2 GENERATED ALWAYS AS ROW START NOT NULL, "
                        + "a datetime2 GENERATED ALWAYS AS ROW END NOT NULL, PERIOD FOR SYSTEM_TIME (da, a)) "
                        + "WITH (SYSTEM_VERSIONING = ON (HISTORY_TABLE = dbo.dc_nota_storia))");
                String catalog = String.valueOf(LiveEngine.rows(s, "SELECT DB_NAME()").getFirst().getFirst());
                MetaNode history = s.metadata().children(MetadataService.tablesFolder(catalog, "dbo")).join().stream()
                        .filter(n -> n.name().equals("dc_nota_storia")).findFirst().orElseThrow();
                assertEquals("SYSTEM_VERSIONING HISTORY · dbo.dc_nota", history.detail());
            } finally {
                drop(s);
            }
        }
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "ALTER TABLE dbo.dc_nota SET (SYSTEM_VERSIONING = OFF)");
        LiveEngine.attempt(s, "DROP TABLE dbo.dc_nota");
        LiveEngine.attempt(s, "DROP TABLE dbo.dc_nota_storia");
    }
}
