package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Quando un elenco che si aggiorna da sé si può mostrare. */
class CompletionReloadTest {
    private static final CompletionItem PUBLIC = item("public", "schema");

    private static CompletionItem item(String label, String kind) {
        return new CompletionItem(label, label, kind, "", 0, 0);
    }

    /** Come arrivano dal completatore: prima le tabelle, poi gli schemi, al massimo 200. */
    private static List<CompletionItem> withTables(int tables) {
        List<CompletionItem> all = new ArrayList<>();
        for (int i = 0; i < tables; i++) {
            all.add(item("t" + i, "table"));
        }
        all.add(PUBLIC);
        return all.subList(0, Math.min(all.size(), 200));
    }

    @Test
    void conISoliSchemiNonSiApreMentreArrivanoLeTabelle() {
        assertFalse(CompletionPopup.presentable(false, null, List.of(PUBLIC), true));
        assertTrue(CompletionPopup.presentable(false, null, withTables(10), true));
        assertTrue(CompletionPopup.presentable(false, null, List.of(PUBLIC), false));
    }

    @Test
    void lElencoApertoRestaSeLaRigaEvidenziataNonCiSarebbe() {
        assertFalse(CompletionPopup.presentable(true, PUBLIC, withTables(5001), false));
        assertTrue(CompletionPopup.presentable(true, PUBLIC, withTables(10), false));
        assertTrue(CompletionPopup.presentable(true, item("t3", "table"), withTables(5001), false));
    }
}
