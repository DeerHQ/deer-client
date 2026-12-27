package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;

/** Chi si rilegge quando un altro comando cambia le righe di una tabella. */
class RiletturaTest {
    private static MetaNode table(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    @Test
    void laStessaTabellaSiRiconosceDaNomeSchemaECatalogo() {
        assertTrue(TableChanges.same(table(null, "vendite", "clienti"), table(null, "vendite", "clienti")));
        assertFalse(TableChanges.same(table(null, "vendite", "clienti"), table(null, "archivio", "clienti")));
        assertFalse(TableChanges.same(table(null, "vendite", "clienti"), table(null, "vendite", "ordini")));
        assertFalse(TableChanges.same(table("uno", null, "clienti"), table("due", null, "clienti")));
        assertTrue(TableChanges.same(table("uno", null, "clienti"), table(null, null, "clienti")),
                "un catalogo che manca non distingue");
    }

    @Test
    void chiSiToglieNonRicevePiuNiente() {
        List<String> seen = new ArrayList<>();
        BiConsumer<String, MetaNode> listener = (profile, table) -> seen.add(profile + " " + table.name());
        TableChanges.addListener(listener);
        TableChanges.changed("p1", table(null, null, "clienti"));
        TableChanges.removeListener(listener);
        TableChanges.changed("p1", table(null, null, "ordini"));
        assertEquals(List.of("p1 clienti"), seen);
    }
}
