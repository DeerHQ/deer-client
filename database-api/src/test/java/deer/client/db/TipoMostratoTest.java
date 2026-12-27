package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Types;
import org.junit.jupiter.api.Test;

/** Il tipo di una colonna nel navigator: la lunghezza solo ai tipi che l'hanno, con la scala. */
class TipoMostratoTest {
    private static String shown(String type, int jdbcType, int size, int scale) {
        return DdlWriter.shownType(new ColumnDef("c", type, jdbcType, size, scale, true, null, false, null, 1));
    }

    @Test
    void iTipiSenzaLunghezzaNonLaMostrano() {
        // Le dimensioni che i driver di PostgreSQL, SQL Server e MySQL danno davvero a questi tipi.
        assertEquals("serial", shown("serial", Types.INTEGER, 10, 0));
        assertEquals("bool", shown("bool", Types.BIT, 1, 0));
        assertEquals("timestamptz", shown("timestamptz", Types.TIMESTAMP, 35, 6));
        assertEquals("text", shown("text", Types.VARCHAR, Integer.MAX_VALUE, 0));
        assertEquals("varchar", shown("varchar", Types.VARCHAR, Integer.MAX_VALUE, 0));
        assertEquals("numeric", shown("numeric", Types.NUMERIC, 131_089, 0));
        assertEquals("uniqueidentifier", shown("uniqueidentifier", Types.CHAR, 36, 0));
        assertEquals("money", shown("money", Types.DECIMAL, 19, 4));
        assertEquals("ENUM", shown("ENUM", Types.CHAR, 7, 0));
        assertEquals("_varchar", shown("_varchar", Types.ARRAY, 30, 0));
        assertEquals("NUMBER", shown("NUMBER", Types.NUMERIC, 38, -127));
        assertEquals("bit", shown("bit", Types.BIT, 1, 0));
    }

    @Test
    void lunghezzaEScalaDoveCiSono() {
        assertEquals("varchar(80)", shown("varchar", Types.VARCHAR, 80, 0));
        assertEquals("bpchar(3)", shown("bpchar", Types.CHAR, 3, 0));
        assertEquals("numeric(12,2)", shown("numeric", Types.NUMERIC, 12, 2));
        assertEquals("numeric(12)", shown("numeric", Types.NUMERIC, 12, 0));
        assertEquals("bit(8)", shown("bit", Types.OTHER, 8, 0));
        assertEquals("VARBINARY(16)", shown("VARBINARY", Types.VARBINARY, 16, 0));
        assertEquals("CHARACTER VARYING(50)", shown("CHARACTER VARYING", Types.VARCHAR, 50, 0));
    }

    @Test
    void laLunghezzaVaAlSuoPosto() {
        assertEquals("DECIMAL(10,2) UNSIGNED", shown("DECIMAL UNSIGNED", Types.DECIMAL, 10, 2));
        assertEquals("numeric(9) identity", shown("numeric() identity", Types.NUMERIC, 9, 0));
        assertEquals("int identity", shown("int identity", Types.INTEGER, 10, 0));
        assertEquals("DECIMAL(18,3)", shown("DECIMAL(18,3)", Types.DECIMAL, 18, 3));
        assertEquals("TIMESTAMP(6)", shown("TIMESTAMP(6)", Types.TIMESTAMP, 11, 6));
    }
}
