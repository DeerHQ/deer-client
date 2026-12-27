package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Gli script di SQL Server con parentesi quadre, variabili e {@code GO} arrivano al server interi. */
@Tag(LiveEngine.TAG)
class LiveBatchTest {
    private static List<ExecutionResult> run(DatabaseSession s, String script) {
        return ScriptRunner.statements(script, s.plugin().flavor()).stream()
                .map(sql -> s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join()).toList();
    }

    private static String cell(ExecutionResult result) {
        return assertInstanceOf(ExecutionResult.Rows.class, result).rows().getFirst().getFirst().toString();
    }

    @Test
    void gliScriptDiSqlServerArrivanoInteri() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I lotti con GO sono di SQL Server");
        try (DatabaseSession s = engine.open()) {
            var names = run(s, "SELECT 1 AS [prova;anno]; SELECT 2 AS [prova:anno];");
            assertEquals(List.of("prova;anno", "prova:anno"), names.stream()
                    .map(r -> ((ExecutionResult.Rows) r).columns().getFirst().label()).toList());

            var variable = run(s, "DECLARE @utente int = 2; SELECT @utente;");
            assertEquals(1, variable.size());
            assertEquals("2", cell(variable.getFirst()));

            assertEquals(List.of("1", "2"),
                    run(s, "SELECT 1;\nGO\nSELECT 2;\nGO\n").stream().map(LiveBatchTest::cell).toList());
        }
    }

    @Test
    void unLottoDaTuttiIRisultatiEGliErroriDopoIlPrimo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I lotti con GO sono di SQL Server");
        try (DatabaseSession s = engine.open()) {
            var results = run(s, "CREATE TABLE #lotto (id int);\nDECLARE @a int = 7;\nINSERT INTO #lotto VALUES (@a), (8);"
                    + "\nSELECT id FROM #lotto WHERE id = @a;\nSELECT @a + 1;\nSELECT COUNT(*) FROM #lotto;");
            assertEquals(3, results.size());
            ExecutionResult batch = results.get(1);
            assertEquals("7", cell(batch));
            assertEquals(2, batch.following().size());
            assertEquals(2, assertInstanceOf(ExecutionResult.Update.class, batch.following().getFirst()).count());
            assertEquals("8", cell(batch.following().getLast()));

            String failing = "DECLARE @a int = 0; SELECT @a; SELECT 1 / @a;";
            var error = assertThrows(CompletionException.class, () -> run(s, failing));
            assertTrue(error.getCause().getMessage().toLowerCase(java.util.Locale.ROOT).contains("zero"),
                    error.getCause().getMessage());
        }
    }

    @Test
    void inCommitManualeUnLottoConLOutputDelServerRestaInSospeso() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I lotti con GO sono di SQL Server");
        try (DatabaseSession s = engine.open(engine.profile(false))) {
            run(s, "CREATE TABLE #somma (id int, n int); INSERT INTO #somma VALUES (1, 0);");
            s.commit().join();
            ExecutionOptions output = ExecutionOptions.DEFAULT.confirm().withServerOutput(m -> {});

            String sql = "DECLARE @a int = 1; SELECT n FROM #somma WHERE id = @a;"
                    + " UPDATE #somma SET n = n + 1 WHERE id = @a; SELECT n FROM #somma WHERE id = @a;";
            ExecutionResult batch = s.execute(sql, output).join();
            assertEquals("0", cell(batch));
            assertTrue(s.transactionPending());
            s.rollback().join();

            // Lo stesso se a fallire è un'istruzione dopo quella che ha scritto.
            assertThrows(CompletionException.class, () -> s.execute(
                    "DECLARE @a int = 0; UPDATE #somma SET n = n + 1; SELECT 1 / @a;", output).join());
            assertTrue(s.transactionPending());
        }
    }

    @Test
    void unaLetturaConUnaVariabileSiSfogliaESiEsporta() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I lotti con GO sono di SQL Server");
        String sql = "DECLARE @n int = 1200; SELECT TOP (@n) a.object_id FROM sys.all_objects a CROSS JOIN sys.schemas";
        try (DatabaseSession s = engine.open()) {
            var first = assertInstanceOf(ExecutionResult.Rows.class, s.execute(sql, ExecutionOptions.DEFAULT).join());
            assertTrue(first.hasMore());
            int rows = first.rows().size();
            boolean more = true;
            while (more) {
                var page = s.fetchMore(first.cursor(), 500, 0).join();
                rows += page.rows().size();
                more = page.hasMore();
            }
            assertEquals(1200, rows);

            List<Object> exported = new ArrayList<>();
            RowSink sink = new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) {}

                @Override
                public void row(List<Object> values) {
                    exported.add(values.getFirst());
                }

                @Override
                public void end() {}
            };
            s.stream("DECLARE @t TABLE (id int); INSERT INTO @t VALUES (5); SELECT id FROM @t",
                    ExecutionOptions.DEFAULT.confirm(), sink).join();
            assertEquals("[5]", exported.toString());
        }
    }
}
