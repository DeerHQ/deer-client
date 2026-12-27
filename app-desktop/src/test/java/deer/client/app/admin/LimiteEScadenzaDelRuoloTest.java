package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.admin.RoleSpec;
import java.util.List;
import org.junit.jupiter.api.Test;

/** I campi «Limite di connessioni» e «Valido fino al» del modulo dei ruoli. */
class LimiteEScadenzaDelRuoloTest {
    @Test
    void ilLimiteAccettaGliInteriDaZeroEIlCampoVuoto() {
        assertEquals(-1, RoleEditor.connectionLimit(null));
        assertEquals(-1, RoleEditor.connectionLimit("  "));
        assertEquals(-1, RoleEditor.connectionLimit("-1"));
        assertEquals(0, RoleEditor.connectionLimit("0"));
        assertEquals(12, RoleEditor.connectionLimit(" 12 "));
    }

    @Test
    void unLimiteNonPrevistoSiRifiutaENonDiventaNessunLimite() {
        for (String text : List.of("-2", "-9", "aaa", "1,5", "99999999999")) {
            assertThrows(IllegalArgumentException.class, () -> RoleEditor.connectionLimit(text), text);
        }
    }

    @Test
    void laScadenzaDeveEsistere() {
        for (String text : List.of("", " ", "2032-02-29", "2032-03-01 15:10", "2030-12-31 23:59:59")) {
            assertTrue(RoleSpec.validDate(text), text);
        }
        for (String text : List.of("2031-02-29", "2026-37-64 25:66", "2026-04-31", "2026-01-01 24:00",
                "2026-01-01 12:60", "2026-1-1", "domani", "0000-01-01")) {
            assertFalse(RoleSpec.validDate(text), text);
        }
    }
}
