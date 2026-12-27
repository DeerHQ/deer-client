package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le tabelle in una tendina: due voci diverse non hanno lo stesso nome. */
class TableNamesTest {
    private static MetaNode table(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    private static List<String> labels(MetaNode... tables) {
        List<MetaNode> all = List.of(tables);
        return all.stream().map(t -> TableNames.label(all, t)).toList();
    }

    @Test
    void ilDatabaseSiDiceQuandoCeNEPiuDiUno() {
        assertEquals(List.of("copia.a_conf", "negozio.a_conf", "negozio.b"),
                labels(table("copia", null, "a_conf"), table("negozio", null, "a_conf"), table("negozio", null, "b")));
        assertEquals(List.of("uno.dbo.t", "due.dbo.t"), labels(table("uno", "dbo", "t"), table("due", "dbo", "t")));
    }

    @Test
    void conUnDatabaseSoloIlNomeRestaQuelloDiSempre() {
        assertEquals(List.of("a", "b"), labels(table("negozio", null, "a"), table("negozio", null, "b")));
        assertEquals(List.of("public.a", "vendite.a"), labels(table("db", "public", "a"), table("db", "vendite", "a")));
        assertEquals(List.of("a"), labels(table(null, null, "a")));
        assertEquals("", TableNames.label(List.of(), null));
    }
}
