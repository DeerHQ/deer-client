package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RoutineRunner;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Una routine con un parametro in ingresso e uno in entrambe le direzioni, sul motore vero. */
@Tag(LiveEngine.TAG)
class LiveRoutineTest {

    @Test
    void laProceduraRestituisceIlValoreCalcolato() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String create = switch (engine.id()) {
            case "postgresql" -> "CREATE PROCEDURE deer_somma(a int, INOUT b int) LANGUAGE plpgsql "
                    + "AS $$ BEGIN b := a + b; END $$";
            case "sqlserver" -> "CREATE PROCEDURE dbo.deer_somma @a int, @b int OUTPUT AS SET @b = @a + @b";
            case "mysql", "mariadb" -> "CREATE PROCEDURE deer_somma(IN a int, INOUT b int) SET b = a + b";
            case "oracle" -> "CREATE PROCEDURE \"deer_somma\"(a IN NUMBER, b IN OUT NUMBER) AS BEGIN b := a + b; END;";
            default -> null;
        };
        assumeTrue(create != null, engine.id() + ": routine non gestite");
        boolean mysql = engine.id().equals("mysql") || engine.id().equals("mariadb");
        String drop = engine.id().equals("oracle") ? "DROP PROCEDURE \"deer_somma\"" : "DROP PROCEDURE deer_somma";
        try (DatabaseSession session = engine.open()) {
            session.execute(create, ExecutionOptions.DEFAULT.confirm()).join();
            try {
                MetaNode node = new MetaNode(MetaKind.PROCEDURE, "deer_somma", mysql ? session.databaseName() : null,
                        engine.schema(), null, null, "", true);
                Routines routines = session.plugin().routines().orElseThrow();
                Routines.Routine routine = RoutineRunner.describe(session, node).join().getFirst();
                List<Routines.Argument> arguments = new ArrayList<>();
                arguments.add(new Routines.Argument(Routines.Choice.VALUE, "2", false));
                arguments.add(new Routines.Argument(Routines.Choice.VALUE, "3", false));
                RoutineRunner.Outcome outcome = RoutineRunner.run(session, routines.call(routine, arguments),
                        ExecutionOptions.DEFAULT.confirm(), false).join();
                List<List<Object>> rows = outcome.tables().getLast().rows();
                assertEquals("5", String.valueOf(rows.getFirst().getLast()));
            } finally {
                LiveEngine.attempt(session, drop);
            }
        }
    }
}
