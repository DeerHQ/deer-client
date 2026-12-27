package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class TabellaPuntataTest {
    @Test
    void senzaUnAltroPostoLaTabellaPuntataStaDoveStaChiLaPunta() {
        assertEquals(node("db", "s", "padre"), key(null).target(node("db", "s", "figlia")));
        assertEquals(node("db", null, "padre"), key("").target(node("db", null, "figlia")));
        assertEquals(node(null, null, "padre"), key(null).target(node(null, null, "figlia")));
    }

    @Test
    void nellaTabellaConSchemaLAltroPostoEUnoSchema() {
        assertEquals(node("db", "altro", "padre"), key("altro").target(node("db", "s", "figlia")));
        assertEquals(node(null, "altro", "padre"), key("altro").target(node(null, "s", "figlia")));
    }

    @Test
    void nellaTabellaSenzaSchemaLAltroPostoEUnCatalogo() {
        assertEquals(node("altro", null, "padre"), key("altro").target(node("db", null, "figlia")));
        assertEquals(node("altro", "", "padre"), key("altro").target(node("db", "", "figlia")));
    }

    @Test
    void ilPostoSiConfrontaSoloSuCioCheTuttiEDueDicono() {
        assertTrue(node("db", "s", "a").samePlace(node(null, "S", "b")));
        assertFalse(node("db", "s", "a").samePlace(node("db", "altro", "b")));
        assertFalse(node("db", null, "a").samePlace(node("altro", null, "b")));
    }

    private static ForeignKeyDef key(String refSchema) {
        return new ForeignKeyDef("fk", List.of("ref"), refSchema, "padre", List.of("id"), null, null);
    }

    private static MetaNode node(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }
}
