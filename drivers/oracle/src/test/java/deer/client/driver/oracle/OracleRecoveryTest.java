package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.Recovery;
import java.util.List;
import org.junit.jupiter.api.Test;

class OracleRecoveryTest {
    private final OracleRecovery recovery = new OracleRecovery();

    @Test
    void ilRipristinoRidaIlNomeAgliIndiciSoloSenzaNomeNuovo() {
        Recovery.Dropped dropped = new Recovery.Dropped("APP", "BIN$a", "ORDINI", "", null, true,
                List.of(new Recovery.Kept("BIN$i", "ORDINI_IX"), new Recovery.Kept("BIN$p", "SYS_C001")), List.of());
        OraclePlugin plugin = new OraclePlugin();

        assertEquals(List.of("FLASHBACK TABLE \"APP\".\"BIN$a\" TO BEFORE DROP",
                "ALTER INDEX \"APP\".\"BIN$i\" RENAME TO \"ORDINI_IX\""), recovery.restore(plugin, dropped, ""));
        assertEquals(List.of("FLASHBACK TABLE \"APP\".\"BIN$a\" TO BEFORE DROP RENAME TO \"COPIA\""),
                recovery.restore(plugin, dropped, "COPIA"));
    }
}
