package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** L'SQL predefinito dell'analisi dei risultati sul server. */
class AnalisiSqlTest {
    private static final DatabasePlugin STANDARD = new DatabasePlugin() {
        @Override
        public String id() {
            return "prova";
        }

        @Override
        public String displayName() {
            return "Prova";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return null;
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:prova";
        }
    };

    @Test
    void laQueryDiventaUnaTabellaDerivataSenzaPuntoEVirgola() {
        assertEquals("(\nSELECT 1\n) deer_q", STANDARD.derivedTable("SELECT 1 ;; "));
    }

    @Test
    void lAggregazioneRaggruppaQuotaEOrdina() {
        String sql = STANDARD.aggregateQuery("SELECT * FROM t", List.of("città"),
                List.of(new AggregateColumn(Aggregation.SUM, "imp\"orto", "somma"),
                        new AggregateColumn(Aggregation.AVG, "importo", "media")));
        assertEquals("SELECT \"città\", SUM(\"imp\"\"orto\") AS \"somma\", AVG(\"importo\" * 1.0) AS \"media\"\n"
                + "FROM (\nSELECT * FROM t\n) deer_q\nGROUP BY \"città\"\nORDER BY \"città\"", sql);
    }

    @Test
    void senzaColonneDaRaggruppareNonCiSonoGroupByNeOrderBy() {
        String sql = STANDARD.aggregateQuery("SELECT * FROM t", List.of(),
                List.of(new AggregateColumn(Aggregation.COUNT, "id", "n")));
        assertFalse(sql.contains("GROUP BY"));
        assertTrue(sql.startsWith("SELECT COUNT(\"id\") AS \"n\"\nFROM"));
        assertThrows(IllegalArgumentException.class, () -> STANDARD.aggregateQuery("SELECT 1", List.of(), List.of()));
        assertTrue(STANDARD.aggregateQuery("SELECT 1", List.of("a"), List.of(new AggregateColumn(Aggregation.COUNT, "*",
                "n"))).startsWith("SELECT \"a\", COUNT(*) AS \"n\""));
    }

    @Test
    void ilProfiloContaRigheValoriDistintiELaMediaSoloPerINumeri() {
        String numeric = STANDARD.columnProfileQuery("SELECT * FROM t", "x", true);
        assertTrue(numeric.contains("COUNT(*) AS \"righe\""));
        assertTrue(numeric.contains("COUNT(DISTINCT \"x\") AS \"distinti\""));
        assertTrue(numeric.contains("AVG(\"x\" * 1.0) AS \"media\""));
        assertFalse(STANDARD.columnProfileQuery("SELECT * FROM t", "x", false).contains("AVG"));
    }

    @Test
    void dueColonneOmonimePrendonoNomiDiversi() {
        assertEquals(List.of("id", "id_2", "ID_3", "id_2_2"),
                AnalysisSql.uniqueNames(List.of("id", "id", "ID", "id_2")));
        assertEquals(List.of("colonna", "colonna_2"), AnalysisSql.uniqueNames(List.of("", " ")));
        String lungo = "x".repeat(63);
        assertEquals(List.of(lungo, "x".repeat(24) + "_2"), AnalysisSql.uniqueNames(List.of(lungo, lungo)));
        assertEquals("SELECT * FROM (\nSELECT a.id, b.id FROM a, b\n) deer_q (\"id\", \"id_2\")",
                STANDARD.renamedColumnsQuery("SELECT a.id, b.id FROM a, b;", List.of("id", "id_2")));
        assertEquals("WITH deer_q (\"id\", \"id_2\") AS (\nSELECT 1, 2\n)\nSELECT * FROM deer_q",
                AnalysisSql.renamedWithCte(STANDARD, "SELECT 1, 2;", List.of("id", "id_2")));
    }

    @Test
    void iValoriPiuFrequentiHannoIlLimiteDelDialetto() {
        assertEquals("SELECT \"x\" AS \"valore\", COUNT(*) AS \"conteggio\"\nFROM (\nSELECT * FROM t\n) deer_q\n"
                + "GROUP BY \"x\"\nORDER BY COUNT(*) DESC\nLIMIT 10", STANDARD.topValuesQuery("SELECT * FROM t", "x", 10));
    }

    @Test
    void lIstogrammaScriveINumeriSenzaEsponenteERifiutaUnaLarghezzaNulla() {
        String sql = STANDARD.histogramQuery("SELECT * FROM t", "x", -2.5, 0.000125);
        assertTrue(sql.contains("FLOOR((\"x\" - (-2.5)) / 0.000125)"), sql);
        assertTrue(sql.contains("WHERE \"x\" IS NOT NULL"));
        assertThrows(IllegalArgumentException.class, () -> STANDARD.histogramQuery("SELECT 1", "x", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> STANDARD.histogramQuery("SELECT 1", "x", 0, Double.NaN));
    }

    @Test
    void senzaTipiSpazialiLaRiletturaLasciaLeColonneComeSono() {
        assertFalse(STANDARD.isSpatialType("geometry"));
        assertEquals("SELECT \"a\", \"g\" AS \"g\"\nFROM (\nSELECT 1\n) deer_q",
                STANDARD.spatialWktQuery("SELECT 1", List.of("a", "g"), Set.of("g")));
    }

    @Test
    void lOrderByDiPrimoLivelloSiRiconosceFuoriDaStringheECommenti() {
        assertTrue(AnalysisSql.hasTopLevelOrderBy("SELECT * FROM t ORDER BY a"));
        assertTrue(AnalysisSql.hasTopLevelOrderBy("select * from t\norder\n  by a"));
        assertFalse(AnalysisSql.hasTopLevelOrderBy("SELECT * FROM (SELECT * FROM t ORDER BY a) x"));
        assertFalse(AnalysisSql.hasTopLevelOrderBy("SELECT 'ORDER BY' FROM t -- ORDER BY a"));
        assertFalse(AnalysisSql.hasTopLevelOrderBy("SELECT \"order by\" FROM t /* ORDER BY */"));
        assertTrue(AnalysisSql.hasTopLevelWord("SELECT TOP 5 * FROM t", "top"));
    }
}
