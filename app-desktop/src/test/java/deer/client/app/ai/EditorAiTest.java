package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EditorAiTest {
    @Test
    void unaRispostaDiSoliCommentiNonEUnaQuery() {
        assertTrue(EditorAi.onlyComments("-- Lo schema non è stato fornito: non si può rispondere con SQL."));
        assertTrue(EditorAi.onlyComments("\n  -- uno\n\n-- due\n"));
        assertFalse(EditorAi.onlyComments("-- conta i clienti\nSELECT count(*) FROM clienti;"));
    }

    @Test
    void laCorrezioneNonRaddoppiaIlPuntoEVirgola() {
        assertEquals("SELECT 1", EditorAi.sameEnding("SELEC 1", "SELECT 1;"));
        assertEquals("SELECT 1;", EditorAi.sameEnding("SELEC 1;", "SELECT 1;"));
    }
}
