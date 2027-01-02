package deer.client.sqltools.builder;

import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class NotGruppoTest {
    @Test
    void notDavantiAUnGruppoVaETorna() {
        QueryModel model = QueryParser.parse("SELECT a FROM t WHERE a = 1 AND NOT (b = 2 OR c = 3)",
                SqlFlavor.STANDARD).model().orElseThrow();
        String sql = QuerySql.generate(model, QueryDialect.standard());
        assertTrue(sql.contains("AND NOT (t.\"b\" = 2"), sql);
    }
}
