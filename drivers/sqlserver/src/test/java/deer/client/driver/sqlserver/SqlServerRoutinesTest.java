package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.Routines;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerRoutinesTest {

    @Test
    void laChiamataDichiaraLeUsciteESaltaIPredefiniti() {
        var in = new Routines.Parameter("@a", "int", Routines.Direction.IN, true, null, true);
        var out = new Routines.Parameter("@b", "int", Routines.Direction.INOUT, true, null, true);
        var routine = new Routines.Routine(null, "dbo", null, "p", false, List.of(in, out), "int", false);
        var call = new SqlServerRoutines(new SqlServerPlugin()).call(routine, List.of(
                new Routines.Argument(Routines.Choice.DEFAULT, "", false),
                new Routines.Argument(Routines.Choice.NULL, "", false)));
        assertEquals("""
                DECLARE @deer_1 int = NULL;
                DECLARE @deer_return int;
                EXEC @deer_return = [dbo].[p] @b = @deer_1 OUTPUT;
                SELECT @deer_return AS [return], @deer_1 AS [@b];""", call.script());
    }
}
