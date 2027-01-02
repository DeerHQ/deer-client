package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.VersionFeature;
import deer.client.db.VersionTarget;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScriptClausesTest {

    @Test
    void leClausoleSiToccanoSoloNelCodice() {
        String ddl = "CREATE TABLE \"LOGGING\" (a int DEFAULT 'PCTFREE 10') PCTFREE 10 STORAGE(INITIAL 1) LOGGING;";
        assertEquals("CREATE TABLE \"LOGGING\" (a int DEFAULT 'PCTFREE 10');", ScriptClauses.without(ddl,
                List.of("\\bPCTFREE\\s+\\d+", "\\bSTORAGE\\s*\\([^()]*\\)", "\\b(?:NO)?LOGGING\\b")));
    }

    @Test
    void soloLeVersioniPiuVecchieMancanoDellaFunzione() {
        var feature = new VersionFeature("IDENTITY", "\\bAS\\s+IDENTITY\\b", new VersionTarget("10", 10, 0));
        String ddl = "id int GENERATED ALWAYS AS IDENTITY";
        assertEquals(List.of(feature), ScriptClauses.unavailable(ddl, List.of(feature), new VersionTarget("9.6", 9, 6)));
        assertTrue(ScriptClauses.unavailable(ddl, List.of(feature), new VersionTarget("10", 10, 0)).isEmpty());
        assertTrue(ScriptClauses.unavailable("-- AS IDENTITY", List.of(feature),
                new VersionTarget("9.6", 9, 6)).isEmpty());
    }

    @Test
    void iTriggerSiRiconoscono() {
        assertTrue(ScriptClauses.isTrigger("-- nota\nCREATE OR REPLACE EDITIONABLE TRIGGER \"S\".\"T\" BEFORE x"));
        assertTrue(ScriptClauses.isTrigger("CREATE DEFINER=`a`@`%` TRIGGER t BEFORE INSERT ON x FOR EACH ROW SET @a=1"));
        assertFalse(ScriptClauses.isTrigger("CREATE TABLE trigger_log (a int)"));
    }
}
