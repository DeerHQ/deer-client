package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.backup.DataPump;
import java.util.List;
import org.junit.jupiter.api.Test;

class OracleDataPumpTest {
    private final DataPump pump = new OracleDataPump();

    @Test
    void nessunTestoPortaUnaPassword() {
        DataPump.Export export = new DataPump.Export(DataPump.Scope.SCHEMAS, "", List.of("app"),
                DataPump.Content.ALL, "", "DIR", "a.dmp", "J1");
        DataPump.Import load = new DataPump.Import(DataPump.Scope.SCHEMAS, "", List.of("app"), DataPump.Content.ALL,
                "DIR", "a.dmp", "app", "copia", "", "", DataPump.TableAction.SKIP, "J2");
        for (String text : List.of(pump.exporting(export).sql(), pump.importing(load).sql(),
                pump.parameterFile(export), pump.parameterFile(load),
                pump.rmanScript(DataPump.RmanTemplate.FULL, ""))) {
            String upper = text.toUpperCase(java.util.Locale.ROOT);
            assertFalse(upper.contains("PASSWORD") || upper.contains("IDENTIFIED BY") || upper.contains("USERID="),
                    text);
        }
        assertTrue(pump.importing(load).sql().contains("'REMAP_SCHEMA', 'APP', 'COPIA'"));
    }
}
