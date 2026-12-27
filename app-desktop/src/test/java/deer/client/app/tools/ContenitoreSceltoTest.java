package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class ContenitoreSceltoTest {
    private static MetaNode node(MetaKind kind, String name, String catalog, String schema) {
        return new MetaNode(kind, name, catalog, schema, null, null, "", false);
    }

    @Test
    void loStrumentoParteDalloSchemaDellOggettoScelto() {
        List<MetaNode> schemas = List.of(node(MetaKind.SCHEMA, "collaudo", null, "collaudo"),
                node(MetaKind.SCHEMA, "public", null, "public"));
        assertEquals(1, Containers.indexFor(schemas, node(MetaKind.SCHEMA, "public", null, "public")));
        assertEquals(1, Containers.indexFor(schemas, node(MetaKind.TABLE, "clienti", null, "public")));
        assertEquals(1, Containers.indexFor(schemas,
                MetaNode.folder(MetaKind.TABLE, "Tabelle", null, "public", null)));
        assertEquals(0, Containers.indexFor(schemas, null));
        assertEquals(0, Containers.indexFor(schemas, node(MetaKind.TABLE, "t", null, "altrove")));
        List<MetaNode> catalogs = List.of(node(MetaKind.CATALOG, "a", "a", null),
                node(MetaKind.CATALOG, "b", "b", null));
        assertEquals(1, Containers.indexFor(catalogs, node(MetaKind.TABLE, "t", "b", null)));
    }
}
