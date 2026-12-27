package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.engine.ValueFormatter;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class FiltriTest {
    private static final java.util.function.UnaryOperator<String> Q = SqlLiterals.STANDARD_QUOTER;

    private static CellFilter f(String col, int type, CellFilter.Operator op, Object... values) {
        return new CellFilter(col, 0, type, op, Arrays.asList(values));
    }

    @Test
    void iLetteraliRaddoppianoGliApiciEControllanoINumeri() {
        assertEquals("'O''Hara'", SqlLiterals.literal("O'Hara"));
        assertEquals("'x'' OR ''1''=''1'", SqlLiterals.literal("x' OR '1'='1"));
        assertEquals("42", SqlLiterals.literal(42));
        assertEquals("1.50", SqlLiterals.literal(new BigDecimal("1.50")));
        assertEquals("NULL", SqlLiterals.literal(null));
        assertEquals("TRUE", SqlLiterals.literal(true));
        assertEquals("DATE '2024-03-01'", SqlLiterals.literal(LocalDate.of(2024, 3, 1)));
        assertEquals("TIMESTAMP '2024-03-01 13:45'", SqlLiterals.literal(LocalDateTime.of(2024, 3, 1, 13, 45)));
        assertEquals("DATE '2024-03-01'", SqlLiterals.literal(java.sql.Date.valueOf("2024-03-01")));
        assertEquals("X'cafe'", SqlLiterals.literal(new byte[] {(byte) 0xca, (byte) 0xfe}));
        assertThrows(IllegalArgumentException.class, () -> SqlLiterals.literal(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> SqlLiterals.literal(
                new ValueFormatter.Binary(new byte[] {1, 2}, 1000)));
    }

    @Test
    void unaStringaNumericaInUnaColonnaNumericaDiventaNumeroSoloSeValida() {
        assertEquals("12", SqlLiterals.literal("12", Types.INTEGER));
        assertEquals("'12; DROP TABLE t'", SqlLiterals.literal("12; DROP TABLE t", Types.INTEGER));
        assertEquals("'12'", SqlLiterals.literal("12", Types.VARCHAR));
    }

    @Test
    void ilQuotatoreStandardRaddoppiaLeVirgolette() {
        assertEquals("\"a\"\"b\"", Q.apply("a\"b"));
    }

    @Test
    void ogniOperatoreDiventaLaSuaCondizione() {
        assertEquals("\"n\" = 5", f("n", Types.INTEGER, CellFilter.Operator.EQUAL, 5).toSql(Q));
        assertEquals("\"n\" <> 'a'", f("n", Types.VARCHAR, CellFilter.Operator.NOT_EQUAL, "a").toSql(Q));
        assertEquals("\"n\" > 5", f("n", Types.INTEGER, CellFilter.Operator.GREATER, 5).toSql(Q));
        assertEquals("\"n\" < 5", f("n", Types.INTEGER, CellFilter.Operator.LESS, 5).toSql(Q));
        assertEquals("\"n\" >= 5", f("n", Types.INTEGER, CellFilter.Operator.GREATER_OR_EQUAL, 5).toSql(Q));
        assertEquals("\"n\" <= 5", f("n", Types.INTEGER, CellFilter.Operator.LESS_OR_EQUAL, 5).toSql(Q));
        assertEquals("\"n\" IS NULL", f("n", Types.INTEGER, CellFilter.Operator.IS_NULL).toSql(Q));
        assertEquals("\"n\" IS NOT NULL", f("n", Types.INTEGER, CellFilter.Operator.IS_NOT_NULL).toSql(Q));
        assertEquals("\"n\" IN (1, 2)", f("n", Types.INTEGER, CellFilter.Operator.IN, 1, 2, 1).toSql(Q));
    }

    @Test
    void ugualeANullDiventaIsNull() {
        CellFilter eq = new CellFilter("n", 0, Types.INTEGER, CellFilter.Operator.EQUAL, Collections.singletonList(null));
        assertEquals("\"n\" IS NULL", eq.toSql(Q));
        CellFilter ne = new CellFilter("n", 0, Types.INTEGER, CellFilter.Operator.NOT_EQUAL,
                Collections.singletonList(null));
        assertEquals("\"n\" IS NOT NULL", ne.toSql(Q));
        assertEquals("(\"n\" IN ('a') OR \"n\" IS NULL)", f("n", Types.VARCHAR, CellFilter.Operator.IN, "a", null)
                .toSql(Q));
    }

    @Test
    void likeCercaIlValoreEScappaIJolly() {
        assertEquals("\"n\" LIKE '%abc%'", f("n", Types.VARCHAR, CellFilter.Operator.CONTAINS, "abc").toSql(Q));
        assertEquals("\"n\" LIKE '%50!%!_x!!%' ESCAPE '!'", f("n", Types.VARCHAR, CellFilter.Operator.CONTAINS,
                "50%_x!").toSql(Q));
        assertEquals("\"n\" LIKE '%l''a%'", f("n", Types.VARCHAR, CellFilter.Operator.CONTAINS, "l'a").toSql(Q));
    }

    @Test
    void piuFiltriSiUnisconoConAnd() {
        String sql = CellFilter.and(List.of(f("a", Types.INTEGER, CellFilter.Operator.EQUAL, 1),
                f("b", Types.VARCHAR, CellFilter.Operator.IS_NULL)), Q);
        assertEquals("\"a\" = 1 AND \"b\" IS NULL", sql);
        assertEquals("", CellFilter.and(List.of(), Q));
    }

    @Test
    void ilFiltroInMemoriaConfrontaINumeriComeNumeri() {
        List<Object> dieci = List.of(10);
        List<Object> nove = List.of(9);
        assertTrue(f("n", Types.INTEGER, CellFilter.Operator.GREATER, 9).test(dieci));
        assertFalse(f("n", Types.INTEGER, CellFilter.Operator.GREATER, 9).test(nove));
        assertTrue(f("n", Types.INTEGER, CellFilter.Operator.EQUAL, new BigDecimal("10.0")).test(dieci));
        assertTrue(f("n", Types.INTEGER, CellFilter.Operator.IN, 1, 9).test(nove));
        assertTrue(f("n", Types.VARCHAR, CellFilter.Operator.CONTAINS, "OSS").test(List.of("rosso")));
        assertTrue(f("n", Types.VARCHAR, CellFilter.Operator.IS_NULL).test(Collections.singletonList(null)));
        assertFalse(f("n", Types.INTEGER, CellFilter.Operator.NOT_EQUAL, 9).test(Collections.singletonList(null)));
    }

    /** Un motore che nei letterali legge la barra rovesciata come escape: la raddoppia. */
    private static final SqlLiterals.Dialect BACKSLASH = new SqlLiterals.Dialect(
            (s, jdbcType) -> "'" + s.replace("\\", "\\\\").replace("'", "''") + "'",
            SqlLiterals.Dialect.STANDARD.booleans());

    @Test
    void leStringheSiScrivonoConIlLetteraleDelMotore() {
        String evil = "x\\' OR SLEEP(10) -- ";
        assertEquals("\"n\" = 'x\\\\'' OR SLEEP(10) -- '", f("n", Types.VARCHAR, CellFilter.Operator.EQUAL, evil)
                .toSql(Q, BACKSLASH));
        assertEquals("\"n\" LIKE '%a\\\\''b%'", f("n", Types.VARCHAR, CellFilter.Operator.CONTAINS, "a\\'b")
                .toSql(Q, BACKSLASH));
        assertEquals("\"n\" IN ('a\\\\', 'b')", f("n", Types.VARCHAR, CellFilter.Operator.IN, "a\\", "b")
                .toSql(Q, BACKSLASH));
        assertEquals("\"a\" = '\\\\' AND \"b\" = 1", CellFilter.and(List.of(
                f("a", Types.VARCHAR, CellFilter.Operator.EQUAL, "\\"),
                f("b", Types.INTEGER, CellFilter.Operator.EQUAL, 1)), Q, BACKSLASH));
        assertEquals("'\\\\'", SqlLiterals.literal("\\", Types.VARCHAR, BACKSLASH));
        // I numeri e le date non passano dal letterale stringa.
        assertEquals("12", SqlLiterals.literal("12", Types.INTEGER, BACKSLASH));
    }
}
