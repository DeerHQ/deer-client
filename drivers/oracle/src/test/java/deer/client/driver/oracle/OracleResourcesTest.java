package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleResourcesTest {
    @Test
    void unPianoSenzaRisorseAvvisaENelTestoEntraSoloUnNumero() {
        assertEquals(1, OracleResources.warnings("ora.work.directives",
                List.of(Map.of("GROUP_OR_SUBPLAN", "OTHER_GROUPS", "UTILIZATION_LIMIT", "0"))).size());
        assertThrows(IllegalArgumentException.class, () -> OracleResources.number("1); DROP"));
    }
}
