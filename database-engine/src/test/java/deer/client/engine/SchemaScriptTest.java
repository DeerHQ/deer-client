package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class SchemaScriptTest {

    private static SchemaScript.Item item(MetaKind kind, String name, String ddl) {
        return new SchemaScript.Item(new MetaNode(kind, name, null, "s", null, null, "", true), ddl, List.of(), null,
                true);
    }

    @Test
    void primaCioCheServeEIGiriSonoElencati() {
        var ordered = SchemaScript.order(List.of(
                item(MetaKind.VIEW, "a", "CREATE VIEW a AS SELECT * FROM b"),
                item(MetaKind.VIEW, "b", "CREATE VIEW b AS SELECT 'z' AS c FROM t"),
                item(MetaKind.TABLE, "t", "CREATE TABLE t (a int)"),
                item(MetaKind.VIEW, "x", "CREATE VIEW x AS SELECT * FROM y"),
                item(MetaKind.VIEW, "y", "CREATE VIEW y AS SELECT * FROM x")));
        assertEquals(List.of("t", "b", "a", "x", "y"), ordered.items().stream().map(i -> i.node().name()).toList());
        assertEquals(List.of(List.of("s.x", "s.y")), ordered.cycles());
    }

    @Test
    void loSchemaSiSostituisceSenzaToccareStringheECommenti() {
        String sql = "CREATE TABLE \"S\".t (a text DEFAULT 's.t') TABLESPACE dati; -- s.t";
        assertEquals("CREATE TABLE t (a text DEFAULT 's.t'); -- s.t",
                SchemaScript.rewrite(sql, new SchemaScript.Rewrite("s", "", "")));
        assertEquals("CREATE TABLE \"n\".t (a text DEFAULT 's.t') TABLESPACE altro; -- s.t",
                SchemaScript.rewrite(sql, new SchemaScript.Rewrite("s", "n", "altro")));
    }

    @Test
    void ilGruppoDiFileNonConfondeLaTabellaDiUnIndice() {
        var remove = new SchemaScript.Rewrite(null, null, "");
        assertEquals("CREATE TABLE t (a int)", SchemaScript.rewrite("CREATE TABLE t (a int) ON [PRIMARY]", remove));
        assertEquals("CREATE INDEX i ON [t] ([a])", SchemaScript.rewrite("CREATE INDEX i ON [t] ([a])", remove));
    }
}
