package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SessionSettingTest {
    @Test
    void ilValoreNonPuoUscireDallIstruzione() {
        var text = SessionSetting.text("F", "ALTER SESSION SET F = {}", "x");
        assertEquals("ALTER SESSION SET F = 'a'';b'", text.statement("a';b"));
        var number = SessionSetting.number("L", "SET L {}", "0");
        assertThrows(IllegalArgumentException.class, () -> number.statement("1; drop table t"));
        var flag = SessionSetting.choice("N", "SET N {}", "OFF", "ON", "OFF");
        assertThrows(IllegalArgumentException.class, () -> flag.statement("ON;"));
    }
}
