package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import deer.client.db.plan.PlanCapture;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class MeasuredPlansTest {
    private static final PlanCapture CAPTURE = new PlanCapture() {
        public String enable() {
            return "";
        }

        public String disable() {
            return "";
        }

        public String permissionQuery() {
            return "";
        }

        public String permission() {
            return "";
        }

        public boolean isPlan(List<String> labels) {
            return labels.equals(List.of("PIANO"));
        }
    };

    @Test
    void iPianiEsconoDaiRisultati() {
        var plan = new ExecutionResult.Rows("s", StatementKind.DML, Duration.ZERO, List.of(),
                List.of(new ColumnInfo("PIANO", "xml", 12, "", 0, 0)), List.of(), false);
        var update = new ExecutionResult.Update("s", StatementKind.DML, Duration.ZERO, List.of(), 3, List.of(plan));

        var split = MeasuredPlans.split(update, CAPTURE);

        assertEquals(1, split.plans().size());
        assertTrue(split.result().orElseThrow().following().isEmpty());
        assertTrue(MeasuredPlans.split(plan, CAPTURE).result().isEmpty());
    }
}
