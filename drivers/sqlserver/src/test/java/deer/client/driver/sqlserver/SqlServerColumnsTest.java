package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Types;
import org.junit.jupiter.api.Test;

/** I casi che la prova con il server vero ({@code LiveSqlServerColumnsTest}) confronta con il driver. */
class SqlServerColumnsTest {
    @Test
    void ilNomeDiUnaColonnaIdentityEQuelloDelDriver() {
        assertEquals("int identity", SqlServerColumns.typeName("int", "int", true));
        assertEquals("numeric() identity", SqlServerColumns.typeName("numeric", "numeric", true));
        assertEquals("numero", SqlServerColumns.typeName("numero", "int", true));
        assertEquals("int", SqlServerColumns.typeName("int", "int", false));
    }

    @Test
    void leLunghezzeSonoInCaratteriEMaxESenzaLimite() {
        assertEquals(30, SqlServerColumns.size("nvarchar", 60, 0));
        assertEquals(Integer.MAX_VALUE, SqlServerColumns.size("nvarchar", -1, 0));
        assertEquals(Integer.MAX_VALUE, SqlServerColumns.size("varbinary", -1, 0));
        assertEquals(12, SqlServerColumns.size("decimal", 9, 12));
        assertEquals(27, SqlServerColumns.size("datetime2", 8, 27));
    }

    @Test
    void unTipoSconosciutoLasciaLaLetturaAlDriver() {
        assertNull(SqlServerColumns.jdbcType("vector"));
        assertEquals(Types.TIMESTAMP, SqlServerColumns.jdbcType("datetime2"));
    }

    @Test
    void ogniCatalogoHaIlSuoPrefisso() {
        String sql = SqlServerColumns.sql("[ven]]dite].sys");
        assertEquals(-1, sql.indexOf(" sys."), sql);
    }
}
