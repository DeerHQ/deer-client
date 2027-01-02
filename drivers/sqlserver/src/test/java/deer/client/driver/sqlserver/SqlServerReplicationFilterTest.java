package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerReplicationFilterTest {
    private final Map<String, String> row = Map.of("PUBLISHER_DB", "v", "PUBLICATION", "p", "ARTICLE", "a",
            "TYPE", "transactional");

    @Test
    void senzaFiltriNonEsegueNulla() {
        assertTrue(SqlServerReplication.filters(new SqlServerPlugin(), row, " ", "").isEmpty());
    }

    @Test
    void laVistaDellArticoloVaPerUltima() {
        var sql = SqlServerReplication.filters(new SqlServerPlugin(), row, "x > 1", "nota, foto");
        assertEquals(4, sql.size());
        assertTrue(sql.get(3).contains("sp_articleview"));
    }
}
