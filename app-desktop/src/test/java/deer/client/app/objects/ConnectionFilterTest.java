package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConnectionFilterTest {

    @Test
    void iJollySonoAsteriscoEPuntoInterrogativoSenzaMaiuscole() {
        assertTrue(ConnectionFilter.matches("vend*", "VENDITE_2026"));
        assertTrue(ConnectionFilter.matches("t?st", "test"));
        assertFalse(ConnectionFilter.matches("t?st", "toast"));
        assertTrue(ConnectionFilter.matches("a.b", "A.B"));
        assertFalse(ConnectionFilter.matches("a.b", "axb"));
        assertTrue(ConnectionFilter.matches("*", ""));
        assertFalse(ConnectionFilter.matches("x", null));
    }

    @Test
    void includiVuotoAccettaTuttoEdEscludiVinceSempre() {
        ConnectionFilter f = new ConnectionFilter("", "pg_*, information_schema", "", "tmp_*");
        assertTrue(f.acceptsSchema("public"));
        assertFalse(f.acceptsSchema("pg_catalog"));
        assertFalse(f.acceptsSchema("INFORMATION_SCHEMA"));
        assertTrue(f.acceptsTable("clienti"));
        assertFalse(f.acceptsTable("tmp_import"));
        ConnectionFilter solo = new ConnectionFilter("vendite, acquisti", "", "ord*", "ordini_vecchi");
        assertTrue(solo.acceptsSchema("Vendite"));
        assertFalse(solo.acceptsSchema("hr"));
        assertTrue(solo.acceptsTable("ordini"));
        assertFalse(solo.acceptsTable("ordini_vecchi"));
        assertFalse(solo.acceptsTable("clienti"));
    }

    @Test
    void ilFiltroTieneICataloghiComeSchemiELeAltreCartelleSempre() {
        ConnectionFilter f = new ConnectionFilter("app*", "", "", "log*");
        List<MetaNode> nodes = List.of(
                new MetaNode(MetaKind.CATALOG, "app", "app", null, null, null, "", false),
                new MetaNode(MetaKind.CATALOG, "mysql", "mysql", null, null, null, "", false),
                new MetaNode(MetaKind.TABLE, "log_eventi", null, null, null, null, "", false),
                new MetaNode(MetaKind.VIEW, "clienti_v", null, null, null, null, "", false),
                MetaNode.folder(MetaKind.TABLE, "Tabelle", null, null, null),
                new MetaNode(MetaKind.SEQUENCE, "log_seq", null, null, null, null, "", true));
        assertEquals(List.of("app", "clienti_v", "Tabelle", "log_seq"), f.apply(nodes).stream().map(MetaNode::name)
                .toList());
        assertTrue(ConnectionFilter.NONE.isEmpty());
        assertEquals(nodes, ConnectionFilter.NONE.apply(nodes));
        assertEquals(List.of("a", "b"), ConnectionFilter.patterns(" a , ,b "));
    }
}
