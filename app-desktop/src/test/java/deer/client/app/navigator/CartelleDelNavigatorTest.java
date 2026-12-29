package deer.client.app.navigator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.app.admin.PartitionActions;
import deer.client.db.DbText;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.PluginRegistry;
import org.junit.jupiter.api.Test;

/** I nomi delle cartelle del navigatore. */
class CartelleDelNavigatorTest {
    private static String label(String name) {
        return new NavValue.Meta(null, new MetaNode(MetaKind.FOLDER, name, null, "main", null, MetaKind.FUNCTION, "",
                false)).label();
    }

    @Test
    void leMacroHannoLaLoroCartella() {
        assertEquals(I18n.t("reason.db.MACROS"), label(DbText.MACROS.italian()));
        assertEquals(I18n.t("nav.folder.procedures"), label("Procedure e funzioni"));
    }

    @Test
    void laPartizioneDiUnAltroSchemaSiDistingueDallaSuaOmonimaSottoLaStessaMadre() {
        MetaNode part = new MetaNode(MetaKind.PARTITION, "anno", null, "storico", "ordini", null, "", true,
                "vendita");
        MetaNode local = new MetaNode(MetaKind.PARTITION, "anno", null, "vendita", "ordini", null, "", true);
        assertEquals("storico.anno", new NavValue.Meta(null, part).label());
        assertEquals("anno", new NavValue.Meta(null, local).label());
        assertEquals("vendita.ordini", PartitionActions.parent(part).qualifiedName());
        assertEquals(PartitionActions.parent(part), PartitionActions.parent(local));

        var plugin = PluginRegistry.load().byId("postgresql").orElseThrow();
        var path = NavigatorPane.revealPath(plugin, part);
        assertTrue(path.getFirst().matches().test(new MetaNode(MetaKind.SCHEMA, "vendita", null, "vendita", null, null, "",
                false)));
        assertTrue(path.getLast().matches().test(part));
        assertFalse(path.getLast().matches().test(local));
    }
}
