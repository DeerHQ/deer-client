package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DdlWriter;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

class SourceTextTest {
    private static final MetaNode NODE = new MetaNode(MetaKind.PROCEDURE, "P", null, "S", null, null, "", true);

    @Test
    void ilSorgenteOffuscatoOMancanteNonSiControlla() {
        assertFalse(SourceText.readable(NODE, DdlWriter.unavailable(NODE)).isPresent());
        assertFalse(SourceText.readable(NODE, "CREATE OR REPLACE PROCEDURE \"S\".\"P\" wrapped\na000000\n")
                .isPresent());
        assertTrue(SourceText.readable(NODE, "CREATE PROCEDURE p AS BEGIN NULL; END;").isPresent());
    }
}
