package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RoutineTests;
import deer.client.engine.RoutineTests.Case;
import deer.client.engine.RoutineTests.Check;
import deer.client.engine.RoutineTests.CheckKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Un test di routine sul motore vero: passa, fallisce se la routine sbaglia, invecchia se cambia la firma. */
@Tag(LiveEngine.TAG)
class LiveRoutineSuiteTest {
    private static final String NAME = "dc_rt_doppio";

    private static void create(DatabaseSession s, String engine, String params, int factor) {
        drop(s, engine);
        String sql = switch (engine) {
            case "postgresql" -> "CREATE FUNCTION " + NAME + "(n INT" + params + ") RETURNS INT LANGUAGE sql AS "
                    + "'SELECT n * " + factor + "'";
            case "sqlserver" -> "CREATE PROCEDURE " + NAME + " @n INT" + (params.isEmpty() ? "" : ", @m INT = 0")
                    + " AS SELECT @n * " + factor + " AS r";
            default -> "CREATE PROCEDURE " + NAME + "(n INT" + params + ") SELECT n * " + factor + " AS r";
        };
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static void drop(DatabaseSession s, String engine) {
        String kind = engine.equals("postgresql") ? "FUNCTION" : "PROCEDURE";
        s.execute("DROP " + kind + " IF EXISTS " + NAME, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void laRoutineCambiataFaFallireOInvecchiareIlTest() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String id = engine.id();
        assumeTrue(List.of("postgresql", "mysql", "mariadb", "sqlserver").contains(id), id);
        String call = switch (id) {
            case "postgresql" -> "SELECT " + NAME + "(4) AS r";
            case "sqlserver" -> "EXEC " + NAME + " 4";
            default -> "CALL " + NAME + "(4)";
        };
        try (DatabaseSession s = engine.open()) {
            try {
                create(s, id, "", 2);
                String signature = RoutineTests.signature(s, NAME).join();
                Case test = new Case("doppio", NAME, signature, "", call, "", Map.of(), List.of(),
                        List.of(new Check(CheckKind.VALUE, "r", "8")));
                assertEquals(RoutineTests.Status.PASSED, RoutineTests.run(s, test, Map.of(), false).join().status());
                create(s, id, "", 3);
                var failed = RoutineTests.run(s, test, Map.of(), false).join();
                assertEquals(RoutineTests.Status.FAILED, failed.status());
                assertEquals("12", failed.failures().getFirst().actual());
                create(s, id, ", m INT", 2);
                assertEquals(RoutineTests.Status.OUTDATED,
                        RoutineTests.run(s, test, Map.of(), false).join().status());
            } finally {
                drop(s, id);
            }
        }
    }
}
