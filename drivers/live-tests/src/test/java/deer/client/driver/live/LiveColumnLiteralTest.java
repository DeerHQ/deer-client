package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Un valore letto dalla griglia e riscritto con {@code columnLiteral} torna uguale in una tabella con lo stesso
 * tipo. Trino non converte i testi: senza il tipo rifiuta l'INSERT.
 */
@Tag("servizio")
class LiveColumnLiteralTest {
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(200, 200, true);

    @Test
    void ilValoreRiscrittoEUguale() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("trino"), "i tipi sono scritti per Trino");
        try (DatabaseSession s = engine.open()) {
            for (String value : List.of("DATE '2026-03-04'", "TIMESTAMP '2026-03-04 05:06:07.123456'",
                    "UUID '12151fd2-7586-11e9-8f9e-2a86e4085a59'", "JSON '{\"a\":1}'", "ARRAY[1,2]",
                    "ARRAY['a,b','NULL','','q\"\\']", "ARRAY[DATE '2026-01-02']", "CAST(ARRAY[] AS array(integer))")) {
                ExecutionResult.Rows read = rows(s, "SELECT " + value + " AS v");
                ColumnInfo column = read.columns().getFirst();
                String literal = s.plugin().columnLiteral((String) read.rows().getFirst().getFirst(), column);
                LiveEngine.attempt(s, "DROP TABLE dc_letterali");
                s.execute("CREATE TABLE dc_letterali AS SELECT " + value + " AS v WITH NO DATA", CONFIRMED).get();
                s.execute("INSERT INTO dc_letterali VALUES (" + literal + ")", CONFIRMED).get();
                assertEquals("[[1]]", rows(s, "SELECT count(*) FROM dc_letterali WHERE v = " + value).rows().toString(),
                        literal);
            }
            LiveEngine.attempt(s, "DROP TABLE dc_letterali");
            ExecutionResult.Rows map = rows(s, "SELECT MAP(ARRAY['a'], ARRAY[1]) AS v");
            assertThrows(IllegalArgumentException.class, () -> s.plugin().columnLiteral(
                    (String) map.rows().getFirst().getFirst(), map.columns().getFirst()));
        }
    }

    /** Le esportazioni in {@code INSERT} usano gli stessi letterali di «Genera SQL». */
    @Test
    void lEsportazioneSiRicarica() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("trino"), "i tipi sono scritti per Trino");
        try (DatabaseSession s = engine.open()) {
            String query = "SELECT 1 AS id, DATE '2026-03-04' AS giorno, ARRAY['a,b',NULL,''] AS testi, "
                    + "TIMESTAMP '2026-03-04 05:06:07.123456' AS istante";
            ExecutionResult.Rows read = rows(s, query);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, out, ExportOptions.defaults().withBom(false)
                    .withTableName("dc_esportati").withQuoteIdentifier(s.plugin()::quoteIdentifier)
                    .withColumnLiteral(s.plugin()::columnLiteral))) {
                w.start(read.columns());
                w.row(read.rows().getFirst());
                w.end();
            }
            LiveEngine.attempt(s, "DROP TABLE dc_esportati");
            s.execute("CREATE TABLE dc_esportati AS " + query + " WITH NO DATA", CONFIRMED).get();
            s.execute(out.toString(StandardCharsets.UTF_8).strip().replaceAll(";$", ""), CONFIRMED).get();
            assertEquals(read.rows(), rows(s, "SELECT * FROM dc_esportati").rows());
            LiveEngine.attempt(s, "DROP TABLE dc_esportati");
        }
    }

    private static ExecutionResult.Rows rows(DatabaseSession s, String sql) throws Exception {
        return (ExecutionResult.Rows) s.execute(sql, CONFIRMED).get();
    }
}
