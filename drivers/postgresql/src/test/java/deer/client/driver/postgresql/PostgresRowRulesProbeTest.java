package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PostgresRowRulesProbeTest {

    @Test
    void lUtenteDiSessioneDiventaIlRuoloFuoriDalleStringhe() {
        var probe = PostgresRowRules.probe(new PostgresPlugin(), "rls.create",
                Map.of("SCHEMA_NAME", "s", "TABLE_NAME", "t"),
                List.of("p", "anna", "owner = current_user AND nota <> 'current_user'")).orElseThrow();
        String sql = probe.visible().apply(null);
        assertTrue(sql.contains("owner = 'anna' AND nota <> 'current_user'"), sql);
    }
}
