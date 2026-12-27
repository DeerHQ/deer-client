package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.PluginRegistry;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il generatore dei dati sintetici e il caricamento su SQLite. */
class SyntheticDataTest {
    private static final long SEED = SyntheticData.DEFAULT_SEED;

    @Test
    void lo_stesso_seme_da_la_stessa_impronta_e_un_altro_seme_no() {
        var columns = SyntheticData.mixedColumns();
        String a = SyntheticData.checksum(SEED, columns, 2_000);
        assertEquals(a, SyntheticData.checksum(SEED, columns, 2_000));
        assertNotEquals(a, SyntheticData.checksum(SEED + 1, columns, 2_000));
        assertNotEquals(a, SyntheticData.checksum(SEED, columns, 1_999));
    }

    @Test
    void un_valore_dipende_solo_da_seme_riga_e_colonna() {
        var columns = SyntheticData.mixedColumns();
        List<Object> later = SyntheticData.row(SEED, 777, columns);
        SyntheticData.row(SEED, 1, columns);
        assertEquals(SyntheticData.checksum(SEED, columns, 0), SyntheticData.checksum(SEED, columns, 0));
        assertEquals(later.stream().map(SyntheticData::canonical).toList(),
                SyntheticData.row(SEED, 777, columns).stream().map(SyntheticData::canonical).toList());
    }

    @Test
    void i_tipi_dei_valori_sono_quelli_delle_colonne_e_ci_sono_valori_nulli() {
        var columns = SyntheticData.mixedColumns();
        int nulls = 0;
        int values = 0;
        for (long r = 1; r <= 1_000; r++) {
            List<Object> row = SyntheticData.row(SEED, r, columns);
            assertEquals(r, row.get(0));
            for (int c = 1; c < row.size(); c++) {
                Object v = row.get(c);
                values++;
                if (v == null) {
                    nulls++;
                    continue;
                }
                switch (columns.get(c).type()) {
                    case TEXT -> assertTrue(((String) v).length() <= 80);
                    case DECIMAL -> assertEquals(2, ((BigDecimal) v).scale());
                    case INTEGER -> assertInstanceOf(Integer.class, v);
                    case TIMESTAMPTZ -> assertEquals(0, ((OffsetDateTime) v).getOffset().getTotalSeconds());
                    case JSON -> assertTrue(((String) v).startsWith("{\"riga\":" + r + ","));
                    case BLOB -> assertTrue(((byte[]) v).length >= 16 && ((byte[]) v).length <= 256);
                    case CLOB -> assertTrue(((String) v).length() <= 2_000);
                    case ID -> throw new AssertionError("una sola chiave");
                }
            }
        }
        // Uno su venti, con larghezza: tra il 3% e il 7%.
        assertTrue(nulls > values * 0.03 && nulls < values * 0.07, nulls + " nulli su " + values);
    }

    @Test
    void le_dimensioni_si_scrivono_come_nell_issue() {
        assertEquals(10_000, SyntheticData.size("10k"));
        assertEquals(100_000, SyntheticData.size("100K"));
        assertEquals(1_000_000, SyntheticData.size("1m"));
        assertEquals(10_000_000, SyntheticData.size("10m"));
        assertEquals(1_234, SyntheticData.size("1234"));
        assertThrows(IllegalArgumentException.class, () -> SyntheticData.size("0"));
        assertEquals("1m", SyntheticLoader.label(1_000_000));
        assertEquals("10k", SyntheticLoader.label(10_000));
    }

    @Test
    void le_tabelle_larghe_hanno_le_colonne_chieste() {
        assertEquals(100, SyntheticData.wideColumns(100).size());
        assertEquals(500, SyntheticData.wideColumns(500).size());
        assertEquals("c499", SyntheticData.wideColumns(500).getLast().name());
    }

    @Test
    void un_motore_senza_tipi_si_rifiuta_con_un_messaggio() {
        var e = assertThrows(IllegalArgumentException.class, () -> new SyntheticTypes("motore-che-non-c-e"));
        assertTrue(e.getMessage().contains("motore-che-non-c-e"));
    }

    @Test
    void su_sqlite_conteggi_somme_tipi_e_schema_corrispondono(@TempDir Path dir) throws Exception {
        ConnectionProfile profile = new ConnectionProfile("t", "prova", "sqlite", "", 0,
                dir.resolve("dati.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        try (DatabaseSession s = new ConnectionFactory(PluginRegistry.load(),
                new DriverLibrary(dir.resolve("drivers"))).open(profile, null)) {
            SyntheticLoader loader = new SyntheticLoader(s, new SyntheticTypes("sqlite"), SyntheticLoader::plain,
                    SEED);
            var loaded = loader.mixed(10_000);
            assertEquals("dc_dati_10k", loaded.table());
            assertEquals(SyntheticData.checksum(SEED, SyntheticData.mixedColumns(), 10_000), loaded.checksum());
            SyntheticChecks.mixedMatches(s, "dc_dati_10k", SEED, 10_000);
            SyntheticChecks.mixedTypes(s, SyntheticLoader.plain("dc_dati_10k"), true);
            // Una seconda generazione rifà la stessa tabella, con gli stessi dati.
            assertEquals(loaded.checksum(), loader.mixed(10_000).checksum());
            SyntheticChecks.mixedMatches(s, "dc_dati_10k", SEED, 10_000);

            loader.wide(500, 200);
            assertEquals(500, s.metadata().tableInfo(SyntheticLoader.plain("dc_larga_500")).join().columns().size());
            assertEquals(200L, Long.parseLong(String.valueOf(
                    SyntheticChecks.one(s, "SELECT COUNT(*) FROM \"dc_larga_500\"").getFirst())));

            loader.schema(30, false);
            loader.schema(50, true);
            assertEquals(50L, Long.parseLong(String.valueOf(SyntheticChecks.one(s,
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name LIKE 'dc_schema_%'")
                    .getFirst())));
        }
    }
}
