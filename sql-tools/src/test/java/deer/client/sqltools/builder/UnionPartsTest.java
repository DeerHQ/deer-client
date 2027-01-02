package deer.client.sqltools.builder;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class UnionPartsTest {

    @Test
    void divide_solo_fuori_dalle_parentesi() {
        UnionParts u = UnionParts.split("SELECT a FROM t WHERE a IN (SELECT 1 UNION SELECT 2) union all SELECT b FROM u",
                SqlFlavor.STANDARD);
        assertEquals(List.of("UNION ALL"), u.operators());
        assertEquals("SELECT b FROM u", u.queries().get(1));
        assertEquals("SELECT 1", UnionParts.viewBody("CREATE VIEW v (x) AS SELECT 1", SqlFlavor.STANDARD));
    }
}
