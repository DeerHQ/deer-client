package deer.client.db.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.admin.ServerProcedure.Kind;
import deer.client.db.admin.ServerProcedure.Step;
import java.util.List;
import org.junit.jupiter.api.Test;

class ServerProcedureTest {
    @Test
    void siTornaIndietroDallUltimoSoloPerIPassiEseguiti() {
        var steps = List.of(new Step(0, ToolText.DATABASE.text(), Kind.RUN, "a", "", "via a"),
                new Step(1, ToolText.DATABASE.text(), Kind.RUN, "b", "", "via b"),
                new Step(1, ToolText.DATABASE.text(), Kind.RUN, "c", "", "via c"));
        assertEquals("-- server: S\nvia b\n\n-- server: P\nvia a\n\n",
                ServerProcedure.undo(steps, List.of(0, 1), List.of("P", "S")));
    }

    @Test
    void ilValoreLettoEntraFraApiciRaddoppiati() {
        assertEquals("N'd''a'", new Step(0, ToolText.DATABASE.text(), Kind.READ, "N'{last}'", "", "").sql("d'a"));
    }
}
