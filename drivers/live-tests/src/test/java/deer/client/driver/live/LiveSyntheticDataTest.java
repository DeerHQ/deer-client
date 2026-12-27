package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.engine.DatabaseSession;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Il generatore dei dati sintetici sul motore vero: conteggi,
 * somme, tipi e impronta come su SQLite, e una seconda generazione uguale
 * alla prima.
 */
@Tag(LiveEngine.TAG)
class LiveSyntheticDataTest {
    private static final long ROWS = 20_000;

    @Test
    void i_dati_sintetici_si_caricano_uguali_a_ogni_generazione() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(SyntheticTypes.SUPPORTED.contains(engine.id()), engine.id() + ": tipi del generatore non scritti");
        long seed = SyntheticData.DEFAULT_SEED;
        try (DatabaseSession s = engine.open()) {
            SyntheticLoader loader = new SyntheticLoader(s, new SyntheticTypes(engine.id()),
                    name -> engine.node(MetaKind.TABLE, name), seed);
            try {
                var first = loader.mixed(ROWS);
                SyntheticChecks.mixedMatches(s, first.table(), seed, ROWS);
                SyntheticChecks.mixedTypes(s, engine.node(MetaKind.TABLE, first.table()), false);
                var second = loader.mixed(ROWS);
                assertEquals(first.checksum(), second.checksum());
                SyntheticChecks.mixedMatches(s, second.table(), seed, ROWS);
                var wide = loader.wide(100, 500);
                assertEquals(100, s.metadata().tableInfo(engine.node(MetaKind.TABLE, wide.table())).join()
                        .columns().size());
            } finally {
                for (String t : new String[] {"dc_dati_20k", "dc_larga_100"}) {
                    LiveEngine.attempt(s, "DROP TABLE IF EXISTS " + s.plugin().quoteIdentifier(t));
                }
            }
        }
    }
}
