package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionEstimates;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlScriptSplitter;
import java.util.OptionalLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Le righe che una modifica toccherebbe su un SQL Server vero, dal piano di
 * {@code SET SHOWPLAN_ALL}: la stima è quella giusta e l'istruzione non gira.
 */
@Tag(LiveEngine.TAG)
class LiveSqlServerAffectedRowsTest {
    private static final String ORDERS = "dbo.dc_toccate_ordini";
    private static final String LINES = "dbo.dc_toccate_righe";
    private static final int ROWS = 20_000;

    private LiveEngine engine;
    private DatabaseSession session;

    @BeforeEach
    void creaLeTabelle() throws Exception {
        engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), engine.id() + ": la prova è per il piano di SQL Server");
        session = engine.open();
        drop();
        run("CREATE TABLE " + ORDERS + " (id int PRIMARY KEY, stato int NOT NULL)");
        run("CREATE TABLE " + LINES + " (id int PRIMARY KEY, ordine int NOT NULL REFERENCES " + ORDERS
                + " (id) ON DELETE CASCADE)");
        run("INSERT INTO " + ORDERS + " SELECT n, n % 4 FROM (SELECT TOP (" + ROWS
                + ") ROW_NUMBER() OVER (ORDER BY (SELECT 1)) AS n FROM sys.all_columns a CROSS JOIN sys.all_columns b) t");
        // Tre righe per ordine: con la cascata si toccano più righe di quelle dell'istruzione.
        run("INSERT INTO " + LINES + " SELECT o.id * 3 + k.n, o.id FROM " + ORDERS
                + " o CROSS JOIN (VALUES (0), (1), (2)) k(n)");
        run("UPDATE STATISTICS " + ORDERS + " WITH FULLSCAN");
        run("UPDATE STATISTICS " + LINES + " WITH FULLSCAN");
        assertEquals(ROWS, count(ORDERS));
        assertEquals(3 * ROWS, count(LINES));
    }

    @AfterEach
    void togliLeTabelle() {
        if (session != null) {
            drop();
            session.close();
        }
    }

    @Test
    void laStimaEQuellaDelleRigheDellIstruzioneENienteSiEsegue() {
        near(ROWS, "DELETE FROM " + ORDERS + ";");
        near(ROWS, "UPDATE " + ORDERS + " SET stato = 9");
        near(ROWS / 4, "UPDATE " + ORDERS + " SET stato = 9 WHERE stato = 1");
        near(ROWS / 10, "DELETE FROM " + ORDERS + " WHERE id <= " + ROWS / 10);
        near(ROWS, "MERGE " + ORDERS + " AS d USING " + ORDERS + " AS s ON d.id = s.id "
                + "WHEN MATCHED THEN UPDATE SET stato = 9;");
        assertEquals(ROWS, count(ORDERS), "il DELETE non è stato eseguito");
        assertEquals(3 * ROWS, count(LINES), "né la sua cascata");
        assertEquals(0, count(ORDERS + " WHERE stato = 9"), "né UPDATE e MERGE");
    }

    @Test
    void unMergeSiEsegueAncheSeLoScriptGliToglieIlPuntoEVirgola() throws Exception {
        String merge = "MERGE " + ORDERS + " AS d USING (VALUES (1), (2)) AS s(id) ON d.id = s.id "
                + "WHEN MATCHED THEN UPDATE SET stato = 9";
        // Il motivo della correzione: SQL Server rifiuta un MERGE senza punto e virgola.
        int refused = session.metadata().read((java.sql.Connection c) -> {
            try (var st = c.createStatement()) {
                st.execute(merge);
                return 0;
            } catch (java.sql.SQLException e) {
                return e.getErrorCode();
            }
        }).join();
        assertEquals(10713, refused);
        assertEquals(0, count(ORDERS + " WHERE stato = 9"));

        // Come dall'editor: lo script si divide e ogni istruzione parte da sola.
        for (var st : new SqlScriptSplitter(session.plugin().flavor()).split(merge + ";\nSELECT 1;")) {
            run(st.text());
        }
        assertEquals(2, count(ORDERS + " WHERE stato = 9"));
    }

    @Test
    void unaModificaDiUnaRigaSolaNonSuperaLaSoglia() {
        OptionalLong rows = estimate("DELETE FROM " + ORDERS + " WHERE id = 7");
        assertTrue(rows.isPresent() && rows.getAsLong() <= 1, rows.toString());
    }

    @Test
    void dopoLaStimaLaConnessioneAParteEseguePureDopoUnErrore() throws Exception {
        assertEquals(OptionalLong.empty(), estimate("DELETE FROM dbo.dc_toccate_che_non_ce"));
        // Con SHOWPLAN_ALL ancora acceso la connessione risponderebbe con un piano, non con le righe.
        assertEquals(OptionalLong.of(ROWS),
                ExecutionEstimates.tableRows(session, engine.node(MetaKind.TABLE, "dc_toccate_ordini")).join());
        near(ROWS, "DELETE FROM " + ORDERS);
    }

    /** La stima dell'ottimizzatore: a meno del 10% dalle righe vere, con le statistiche appena calcolate. */
    private void near(long expected, String sql) {
        OptionalLong rows = estimate(sql);
        System.out.println("MISURA righe-toccate vere=" + expected + " stimate=" + rows + " sql=" + sql);
        assertTrue(rows.isPresent() && Math.abs(rows.getAsLong() - expected) <= expected / 10,
                sql + ": attese circa " + expected + ", stimate " + rows);
    }

    private OptionalLong estimate(String sql) {
        return ExecutionEstimates.affectedRows(session, sql).join();
    }

    private long count(String from) {
        return Long.parseLong(String.valueOf(
                LiveEngine.rows(session, "SELECT COUNT(*) FROM " + from).getFirst().getFirst()));
    }

    private void run(String sql) {
        session.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private void drop() {
        LiveEngine.attempt(session, "DROP TABLE IF EXISTS " + LINES);
        LiveEngine.attempt(session, "DROP TABLE IF EXISTS " + ORDERS);
    }
}
