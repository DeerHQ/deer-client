package deer.client.app.navigator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.ai.AiDrag;
import deer.client.app.features.QueryBuilderView;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Map;
import java.util.Set;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import org.junit.jupiter.api.Test;

/** Che cosa parte trascinando un oggetto dal navigator. */
class TrascinaDalNavigatorTest {
    private static final ConnectionProfile PROFILE = new ConnectionProfile("p1", "Prova", "sqlite", "", 0,
            "prova.db", "", "", Map.of(), Environment.DEV, "Prove", false, true, false,
            ConnectionOptions.DEFAULTS);

    private static ClipboardContent drag(MetaKind kind) {
        return NavigatorPane.dragContent(PROFILE, new MetaNode(kind, "clienti", null, "main", null, null, "", false));
    }

    @Test
    void tabelleEVisteVannoSiaNelPannelloAiSiaNelCostruttoreDiQuery() {
        for (MetaKind kind : new MetaKind[] {MetaKind.TABLE, MetaKind.VIEW}) {
            assertEquals(Set.of(AiDrag.FORMAT, QueryBuilderView.TABLE_FORMAT, DataFormat.PLAIN_TEXT),
                    drag(kind).keySet());
        }
    }

    @Test
    void unaVistaMaterializzataVaNelPannelloAi() {
        assertEquals(Set.of(AiDrag.FORMAT, DataFormat.PLAIN_TEXT), drag(MetaKind.MATERIALIZED_VIEW).keySet());
    }

    @Test
    void ilRestoNonSiTrascina() {
        assertTrue(drag(MetaKind.COLUMN).isEmpty());
        assertTrue(drag(MetaKind.SCHEMA).isEmpty());
    }
}
