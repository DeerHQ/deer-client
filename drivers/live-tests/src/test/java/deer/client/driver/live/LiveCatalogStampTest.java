package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il segno delle modifiche dello schema: resta uguale senza DDL e cambia con una tabella nuova. */
@Tag(LiveEngine.TAG)
class LiveCatalogStampTest {
    private static final String SCHEMA = "dc_segno";

    @Test
    void ilSegnoCambiaSoloConLaStruttura() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.scales(), "la prova non sa creare schemi su questo motore");
        String catalog = engine.scaleCatalog(SCHEMA);
        String schema = engine.scaleSchema(SCHEMA);
        try (DatabaseSession s = engine.open()) {
            engine.dropScaleContainer(SCHEMA, 500).forEach(sql -> LiveEngine.attempt(s, sql));
            s.execute(engine.createScaleContainer(SCHEMA), ExecutionOptions.DEFAULT).join();
            String before = s.metadata().catalogStamp(catalog, schema).join();
            assumeTrue(!before.isEmpty(), "il motore non dà un segno");
            assertEquals(before, s.metadata().catalogStamp(catalog, schema).join());
            for (String sql : engine.createScaleTables(SCHEMA, 0, 1)) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertNotEquals(before, s.metadata().catalogStamp(catalog, schema).join());
            engine.dropScaleContainer(SCHEMA, 500).forEach(sql -> LiveEngine.attempt(s, sql));
        }
    }
}
