package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.plan.PlanNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il piano misurato su un server vero: righe note, e la modifica misurata si annulla. */
@Tag(LiveEngine.TAG)
class LiveMeasuredPlanTest {
    private static final String TABLE = "dc_piano_misurato";

    @Test
    void leRigheVereSonoQuelleNoteELaModificaSiAnnulla() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver") || engine.id().equals("oracle"),
                engine.id() + ": la prova è per il piano misurato");
        try (DatabaseSession session = engine.open()) {
            LiveEngine.attempt(session, "DROP TABLE " + TABLE);
            try {
                run(session, "CREATE TABLE " + TABLE + " (id int)");
                for (int i = 0; i < 5; i++) {
                    run(session, "INSERT INTO " + TABLE + " VALUES (" + i + ")");
                }
                assertEquals(5, measured(session, "SELECT * FROM " + TABLE).metrics().actualRows());
                measured(session, "DELETE FROM " + TABLE);
                assertEquals("5", String.valueOf(
                        LiveEngine.rows(session, "SELECT COUNT(*) FROM " + TABLE).getFirst().getFirst()));
            } finally {
                LiveEngine.attempt(session, "DROP TABLE " + TABLE);
            }
        }
    }

    /** L'operazione più in basso, quella che legge la tabella, o la radice se è sola. */
    private static PlanNode measured(DatabaseSession session, String sql) {
        ExecutionResult.Rows rows = session.explain(sql, true, ExecutionOptions.DEFAULT.confirm()).join();
        PlanNode node = session.plugin().planReader().orElseThrow()
                .read(rows.columns().stream().map(c -> c.label()).toList(), rows.rows()).orElseThrow().getFirst();
        while (!node.children().isEmpty()) {
            node = node.children().getFirst();
        }
        return node;
    }

    private static void run(DatabaseSession session, String sql) {
        session.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
