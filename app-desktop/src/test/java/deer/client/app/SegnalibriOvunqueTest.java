package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.features.SearchHit;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** I segnalibri in «Cerca ovunque». */
class SegnalibriOvunqueTest {
    private static String place(MetaKind kind, String catalog, String schema, String table) {
        var p = new ConnectionProfile("q", "qa61", "postgresql", "", 0, "", "", "", Map.of(), Environment.DEV, "",
                false, true, false, null);
        return MainWindowExtras.bookmarkPlace(new SearchHit(p, new MetaNode(kind, "citta", catalog, schema, table,
                null, "", false)));
    }

    @Test
    void dueTabelleOmonimeMostranoLoSchema() {
        assertEquals("qa61 · est", place(MetaKind.TABLE, null, "est", null));
        assertEquals("qa61 · ovest", place(MetaKind.TABLE, null, "ovest", null));
    }

    @Test
    void doveNonCiSonoSchemiSiMostraIlDatabaseEDiUnaColonnaAncheLaTabella() {
        assertEquals("qa61 · negozio", place(MetaKind.TABLE, "negozio", null, null));
        assertEquals("qa61 · est · vie", place(MetaKind.COLUMN, null, "est", "vie"));
        assertEquals("qa61", place(MetaKind.TABLE, null, null, null));
    }
}
