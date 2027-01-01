package deer.client.analysis.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DependencyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.DynamicSql;
import deer.client.sql.RoutineSignature;
import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class CallMapTest {
    private static MetaNode proc(String name) {
        return new MetaNode(MetaKind.PROCEDURE, name, null, "s", null, null, "", false);
    }

    @Test
    void unCicloDiTreRoutineTermina() {
        Map<String, String> calledBy = Map.of("a", "c", "c", "b", "b", "a");
        CallMap.Users users = CallMap.users(proc("a"), n -> CompletableFuture.completedFuture(
                List.of(new DependencyDef("s", calledBy.get(n.name()), "PROCEDURE", true))), 100).join();
        assertEquals(List.of("c", "b"), users.objects().stream().map(MetaNode::name).toList());
        assertFalse(users.truncated());
    }

    @Test
    void lSqlDinamicoSiRiconosce() {
        assertTrue(DynamicSql.uses("BEGIN EXECUTE IMMEDIATE v; END;", SqlFlavor.ORACLE));
        assertTrue(DynamicSql.uses("CREATE PROCEDURE p AS EXEC(@q)", SqlFlavor.SQLSERVER));
        assertTrue(DynamicSql.uses("CREATE FUNCTION f() AS $$ BEGIN EXECUTE q; END $$", SqlFlavor.POSTGRESQL));
        assertFalse(DynamicSql.uses("CREATE PROCEDURE p AS EXEC @r = dbo.q", SqlFlavor.SQLSERVER));
        assertFalse(DynamicSql.uses("BEGIN x := 'EXECUTE IMMEDIATE'; -- DBMS_SQL\nEND;", SqlFlavor.ORACLE));
    }

    @Test
    void laFirmaNonDipendeDalCorpo() {
        String before = "CREATE OR REPLACE PROCEDURE p(a IN NUMBER) IS BEGIN NULL; END;";
        assertFalse(RoutineSignature.changed(before, "create procedure p (a in number) is begin p(a); end;",
                SqlFlavor.ORACLE));
        assertTrue(RoutineSignature.changed(before, "CREATE PROCEDURE p(a IN VARCHAR2) IS BEGIN NULL; END;",
                SqlFlavor.ORACLE));
    }
}
