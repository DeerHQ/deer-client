package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextTableTest {
    private static final List<ColumnInfo> COLUMNS = List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
            new ColumnInfo("nome", "TEXT", Types.VARCHAR), new ColumnInfo("credito", "REAL", Types.REAL));

    @Test
    void colonneFisseConNumeriADestraENullTraParentesi() {
        String text = TextTable.format(COLUMNS, List.of(
                Arrays.asList(1, "Ada", 12.5),
                Arrays.asList(3, "Alan", null),
                Arrays.asList(10, null, 7)), 40);
        assertEquals("""
                id | nome   | credito
                ---+--------+--------
                 1 | Ada    |    12.5
                 3 | Alan   | [NULL]
                10 | [NULL] |       7
                """, text);
    }

    @Test
    void iValoriLunghiSiTroncanoEGliACapoSiVedono() {
        String text = TextTable.format(List.of(new ColumnInfo("nota", "TEXT", Types.VARCHAR)),
                List.of(List.of("riga uno\nriga due"), List.of("breve")), 8);
        assertEquals("""
                nota
                --------
                riga un…
                breve
                """, text);
        assertEquals("ab⏎cd", TextTable.format(List.of(new ColumnInfo("x", "TEXT", Types.VARCHAR)),
                List.of(List.of("ab\ncd")), 40).lines().toList().get(2));
    }

    @Test
    void senzaRigheRestaLIntestazione() {
        assertEquals("id | nome | credito\n---+------+--------\n", TextTable.format(COLUMNS, List.of(), 40));
        assertEquals("", TextTable.format(List.of(), List.of(), 40));
    }

    @Test
    void unaRigaCortaHaNullInFondo() {
        String text = TextTable.format(COLUMNS, List.of(List.of(1)), 40);
        assertEquals("1 | [NULL] | [NULL]", text.lines().toList().get(2).replaceAll("^ +", ""));
    }
}
