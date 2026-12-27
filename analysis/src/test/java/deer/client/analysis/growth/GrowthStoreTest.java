package deer.client.analysis.growth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.engine.DatabaseSession;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GrowthStoreTest {
    private static final ZoneId ROMA = ZoneId.of("Europe/Rome");

    @Test
    void unaFotografiaAlGiornoPerConnessione(@TempDir Path dir) throws Exception {
        try (GrowthStore store = new GrowthStore(dir, ROMA)) {
            Instant day1 = Instant.parse("2026-05-01T08:00:00Z");
            assertTrue(store.record("c", day1, List.of(new TableStat("", "ordini", 100, 8192))));
            assertFalse(store.record("c", day1.plusSeconds(3600), List.of(new TableStat("", "ordini", 150, 8192))));
            assertTrue(store.recordedOn("c", LocalDate.of(2026, 5, 1)));
            assertFalse(store.recordedOn("altra", LocalDate.of(2026, 5, 1)));
            assertTrue(store.record("c", Instant.parse("2026-05-02T08:00:00Z"), List.of(
                    new TableStat("", "ordini", 180, 16384), new TableStat("", "clienti", 3, -1))));
            assertTrue(store.record("c", Instant.parse("2026-05-03T08:00:00Z"), List.of(
                    new TableStat("", "ordini", 300, 16384), new TableStat("", "clienti", 4, -1))));
            assertEquals(3, store.series("c", "", "ordini").size());
            assertEquals(300, store.series("c", "", "ordini").getLast().rows());
            assertEquals(2, store.latest("c").size());
            assertEquals(3, store.snapshots("c"));
            List<GrowthStore.Growth> top = store.topGrowers("c", Instant.parse("2026-04-01T00:00:00Z"), 5);
            assertEquals("ordini", top.getFirst().table());
            assertEquals(200, top.getFirst().rowDelta());
            assertEquals(200.0, top.getFirst().rowPercent(), 1e-9);
            assertEquals(1, top.get(1).rowDelta());
            assertEquals(5, store.forget("c"));
            assertEquals(0, store.snapshots("c"));
        }
    }

    /** Una stima che manca in una fotografia non nasconde le misure che ci sono. */
    @Test
    void leMisureNoteRestanoAncheSeNeMancaQualcuna(@TempDir Path dir) throws Exception {
        try (GrowthStore store = new GrowthStore(dir, ROMA)) {
            Instant now = Instant.parse("2026-05-20T08:00:00Z");
            long[][] ordini = {{410, 41_000}, {18, 1_800}, {5, -1}, {3, 300}, {0, 1}};
            for (long[] o : ordini) {
                store.record("c", now.minusSeconds(o[0] * 86_400), List.of(new TableStat("", "ordini", o[1], 32_768),
                        new TableStat("", "nuova", -1, 8_192 + 410 - o[0]), new TableStat("", "ignota", -1, -1)));
            }
            Instant week = now.minusSeconds(7 * 86_400);
            List<GrowthStore.Growth> all = store.growth("c", week);
            assertEquals(List.of("ordini", "nuova", "ignota"), all.stream().map(GrowthStore.Growth::table).toList());
            assertEquals(-299, all.getFirst().rowDelta());
            assertFalse(all.get(1).rowsKnown());
            assertEquals(5, all.get(1).lastBytes() - all.get(1).firstBytes());
            assertFalse(all.get(2).rowsKnown() || all.get(2).bytesKnown());
            assertEquals(List.of("ordini"), store.topGrowers("c", week, 5).stream()
                    .map(GrowthStore.Growth::table).toList(), "la dashboard mostra righe: senza stima non c'è");
            assertEquals(3, store.series("c", "", "ordini", week).size());
            assertEquals(5, store.series("c", "", "ordini").size());
        }
    }

    @Test
    void lInterruttoreEPerConnessioneESpentoDaPrincipio(@TempDir Path dir) throws Exception {
        GrowthSettings settings = new GrowthSettings(dir);
        assertFalse(settings.isEnabled("c"));
        settings.setEnabled("c", true);
        assertTrue(settings.isEnabled("c"));
        assertFalse(settings.isEnabled("d"));
        settings.setEnabled("c", false);
        assertFalse(settings.isEnabled("c"));
    }

    @Test
    void sulDatabaseSuFileLeRigheSenzaStimaSiContano(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = TestDb.open(dir)) {
            List<TableStat> stats = TableStats.collect(s).join();
            TableStat ordini = stats.stream().filter(t -> t.table().equals("ordini")).findFirst().orElseThrow();
            assertEquals(3, ordini.rows());
            assertEquals(2, stats.stream().filter(t -> t.table().equals("clienti")).findFirst().orElseThrow().rows());
            assertFalse(stats.stream().anyMatch(t -> t.table().equals("totali")), "le viste non sono tabelle");
        }
    }
}
