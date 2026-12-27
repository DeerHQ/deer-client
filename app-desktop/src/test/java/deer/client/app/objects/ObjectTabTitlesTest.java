package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import deer.client.app.objects.ObjectEditorTab.TitleParts;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ObjectTabTitlesTest {
    private static TitleParts table(String connection, String schema) {
        return new TitleParts("clienti", connection, connection, schema);
    }

    private static List<String> titles(TitleParts... tabs) {
        return ObjectEditorTab.titles(List.of(tabs));
    }

    @Test
    void unaSchedaDaSolaHaIlSoloNome() {
        assertEquals(List.of("clienti", "ordini"),
                titles(table("A", "public"), new TitleParts("ordini", "B", "B", "public")));
    }

    @Test
    void dueOmonimeDiconoLaConnessioneOLoSchema() {
        assertEquals(List.of("clienti · A", "clienti · B"), titles(table("A", "public"), table("B", "public")));
        assertEquals(List.of("clienti · public", "clienti · vendite"),
                titles(table("A", "public"), table("A", "vendite")));
    }

    /** PostgreSQL ammette lo stesso nome di trigger su tabelle diverse. */
    @Test
    void dueTriggerOmonimiHannoDueSchede() {
        var profile = new ConnectionProfile("prova", "Prova", "postgresql", "", 0, "", "", "", Map.of(), Environment.DEV,
                "", false, true, false);
        var stato = new MetaNode(MetaKind.TRIGGER, "scorte", null, "public", null, null, "stato", true);
        var archivio = new MetaNode(MetaKind.TRIGGER, "scorte", null, "public", null, null, "archivio", true);
        assertNotEquals(ObjectEditorTab.key(profile, stato), ObjectEditorTab.key(profile, archivio));
        // Riaperto con la sessione, il dettaglio non c'è: la tabella sta in table().
        assertEquals(ObjectEditorTab.key(profile, stato), ObjectEditorTab.key(profile,
                new MetaNode(MetaKind.TRIGGER, "scorte", null, "public", "stato", null, "", false)));
        // Un trigger di evento ha nel dettaglio l'evento, non una tabella.
        assertNull(new MetaNode(MetaKind.TRIGGER, "guardia", null, null, null, null, "ddl_command_end", true)
                .triggerTable());
    }

    @Test
    void loSchemaSiAggiungeSoloDoveLaConnessioneNonBasta() {
        assertEquals(List.of("clienti · A · public", "clienti · A · vendite", "clienti · B"),
                titles(table("A", "public"), table("A", "vendite"), table("B", "public")));
    }
}
