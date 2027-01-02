package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SqlServerChangesTest {
    @Test
    void unInizioTroppoVecchioSiSegnalaInveceDiDareUnElencoParziale() {
        assertTrue(SqlServerChanges.capturedChanges("f", "dbo_t", "2027-01-01", "").contains("THROW"));
        assertFalse(SqlServerChanges.capturedChanges("f", "dbo_t", "", "").contains("THROW"));
        assertTrue(SqlServerChanges.trackedChanges("[dbo].[t]", 5).contains("MIN_VALID_VERSION"));
    }

    @Test
    void leColonneMascheratePassanoDallaMaschera() {
        String sql = SqlServerChanges.capturedChanges("f", "dbo_t", "", "");
        assertTrue(sql.contains("sys.masked_columns"));
        assertTrue(sql.contains("sp_executesql"));
    }
}
