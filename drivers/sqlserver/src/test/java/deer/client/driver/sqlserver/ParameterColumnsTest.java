package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ParameterColumnsTest {
    @Test
    void ogniParametroTrovaLaSuaColonna() {
        assertEquals(List.of("codice"), ParameterColumns.of("SELECT id FROM t WHERE codice = ?"));
        assertEquals(List.of("a b", "x"), ParameterColumns.of("UPDATE dbo.t SET [a b] = ? WHERE t.x <> ? -- y = ?"));
        assertEquals(List.of("c", "d"), ParameterColumns.of("SELECT '?' FROM t WHERE ? = t.c AND ? = d"));
        assertEquals(List.of("x", "x", "y"), ParameterColumns.of("SELECT 1 WHERE x IN (?, ?) AND y NOT IN (?)"));
        assertEquals(List.of("b", "a", "b"),
                ParameterColumns.of("INSERT INTO t (a, b) VALUES (f(1, 2), ?), (?, ?)"));
        assertEquals(List.of(""), ParameterColumns.of("SELECT ?"));
    }
}
