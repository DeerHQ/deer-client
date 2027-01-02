package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ThreePartNamesTest {
    @Test
    void toglieIlDatabaseERiportaLePosizioni() {
        String sql = "SELECT a.x FROM [Due Mari].dbo.t a WHERE a.";
        var s = ThreePartNames.strip(sql, sql.length(), List.of("Due Mari")).orElseThrow();
        assertEquals("SELECT a.x FROM dbo.t a WHERE a.", s.text());
        assertEquals("Due Mari", s.database());
        assertEquals(s.text().length(), s.caret());
        assertEquals(sql.length(), s.original(s.caret()));
        assertEquals(7, s.original(7));
    }
}
