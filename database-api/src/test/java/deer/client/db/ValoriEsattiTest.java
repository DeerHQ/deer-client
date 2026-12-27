package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

/** I tipi delle tabelle copiate e i valori che ci stanno senza cambiare. */
class ValoriEsattiTest {
    private static ColumnDef column(String type, int jdbcType, int size, int scale) {
        return new ColumnDef("v", type, jdbcType, size, scale, true, "", false, "", 1);
    }

    private static boolean kept(ColumnDef column, Object value) {
        return ExactValues.kept(column, value, Integer.MAX_VALUE, false);
    }

    @Test
    void unDecimaleTienePrecisioneEScalaFinoAiLimitiDelMotore() {
        assertEquals("DECIMAL(45,20)", DdlWriter.decimalType(45, 20, 65, 30, "TUTTO"));
        assertEquals("DECIMAL(5,5)", DdlWriter.decimalType(3, 5, 38, 38, "TUTTO"), "scala oltre la precisione");
        assertEquals("DECIMAL(7,0)", DdlWriter.decimalType(5, -2, 38, 38, "TUTTO"), "scala negativa");
        assertEquals("DECIMAL(38,13)", DdlWriter.decimalType(45, 20, 38, 38, "TUTTO"), "prima le cifre intere");
        assertEquals("DECIMAL(38,10)", DdlWriter.decimalType(65, 30, 38, 38, "TUTTO"), "almeno dieci decimali");
        assertEquals("DECIMAL(38,0)", DdlWriter.decimalType(60, 0, 38, 38, "TUTTO"));
        assertEquals("DECIMAL(40,30)", DdlWriter.decimalType(50, 40, 65, 30, "TUTTO"));
        assertEquals("TUTTO", DdlWriter.decimalType(0, -127, 38, 38, "TUTTO"), "NUMBER di Oracle");
        assertEquals("TUTTO", DdlWriter.decimalType(131_089, 0, 38, 38, "TUTTO"));
    }

    @Test
    void unDecimaleConPiuCifreDellaColonnaCambierebbe() {
        ColumnDef money = column("decimal", Types.DECIMAL, 38, 10);
        assertTrue(kept(money, new BigDecimal("12.500000000000000000")), "gli zeri in fondo non contano");
        assertTrue(kept(money, new BigDecimal("1E+3")));
        assertFalse(kept(money, new BigDecimal("12.000000000001")));
        assertTrue(kept(column("numeric", Types.NUMERIC, 0, 0), new BigDecimal("12.000000000001")));
        assertFalse(ExactValues.kept(column("NUMBER", Types.NUMERIC, 0, -127), new BigDecimal("1." + "1".repeat(50)),
                38, false));
        ColumnDef real = column("float8", Types.DOUBLE, 17, 17);
        assertTrue(kept(real, new BigDecimal("0.1")));
        assertFalse(kept(real, new BigDecimal("0.12345678901234567890123")));
    }

    @Test
    void unInteroOltreIlTipoCambierebbe() {
        ColumnDef big = column("bigint", Types.BIGINT, 19, 0);
        assertTrue(kept(big, Long.MIN_VALUE));
        assertFalse(kept(big, new BigInteger("18446744073709551615")));
        assertTrue(kept(column("decimal", Types.DECIMAL, 20, 0), new BigInteger("18446744073709551615")));
        assertFalse(kept(column("int", Types.INTEGER, 10, 0), 4_294_967_295L));
        ColumnDef flag = column("bool", Types.BOOLEAN, 1, 0);
        assertTrue(kept(flag, 1));
        assertFalse(kept(flag, 2));
        assertFalse(kept(flag, new byte[] {1, 2}));
        assertTrue(ExactValues.kept(flag, 2, Integer.MAX_VALUE, true), "dove un booleano è un intero");
    }

    @Test
    void leFrazioniDiSecondoContanoFinoAQuelleDellaColonna() {
        LocalTime t = LocalTime.parse("23:59:59.9999999");
        assertTrue(kept(column("time", Types.TIME, 16, 7), t));
        assertFalse(kept(column("time", Types.TIME, 15, 6), t));
        assertFalse(kept(column("TIME", Types.TIME, 15, 0), t), "senza decimali dichiarati sono sei");
        assertTrue(kept(column("TIMESTAMP(9)", Types.TIMESTAMP, 11, 0), t.atDate(LocalDate.EPOCH)));
        assertFalse(kept(column("DateTime64(3)", Types.TIMESTAMP, 0, 0), LocalTime.parse("10:00:00.1234")
                .atDate(LocalDate.EPOCH)));
        assertTrue(kept(column("date", Types.DATE, 13, 0), LocalDate.EPOCH));
    }
}
