package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ServerMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

/** SHOW WARNINGS ed EXPLAIN di MySQL, senza un server: livelli e stima. */
class MySqlEsecuzioneTest {

    @Test
    void lePagineDiShowWarningsDiventanoNoteOAvvisi() {
        assertEquals(ServerMessage.Kind.NOTICE, MySqlExecution.kind("Note"));
        assertEquals(ServerMessage.Kind.WARNING, MySqlExecution.kind("Warning"));
        assertEquals(ServerMessage.Kind.WARNING, MySqlExecution.kind("Error"));
        assertEquals(ServerMessage.Kind.WARNING, MySqlExecution.kind(null));
    }

    @Test
    void laStimaERowsPerFiltered() {
        assertEquals(250, MySqlExecution.estimate(1000, 25.0));
        assertEquals(1000, MySqlExecution.estimate(1000, 100.0));
        assertEquals(1000, MySqlExecution.estimate(1000, null));
        assertFalse(new MySqlPlugin().transactionalDdl(), "in MySQL il DDL conferma da solo la transazione");
    }

    @Test
    void unaTabellaTemporaneaNonConfermaLaTransazione() {
        for (var plugin : List.of(new MySqlPlugin(), new MariaDbPlugin())) {
            assertTrue(plugin.ddlCommits("CREATE TABLE T ( ID INT )"));
            assertTrue(plugin.ddlCommits("GRANT SELECT ON T TO ADA"));
            assertTrue(plugin.ddlCommits("ALTER TABLE TEMPORARY ADD X INT"));
            assertFalse(plugin.ddlCommits("CREATE TEMPORARY TABLE T ( ID INT )"));
            assertFalse(plugin.ddlCommits("CREATE OR REPLACE TEMPORARY TABLE T ( ID INT )"));
            assertFalse(plugin.ddlCommits("DROP TEMPORARY TABLE T"));
        }
    }
}
