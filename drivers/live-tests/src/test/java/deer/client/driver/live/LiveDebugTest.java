package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.debug.DebugSession.Step;
import deer.client.db.debug.RoutineDebugger;
import deer.client.engine.DatabaseSession;
import deer.client.engine.DebugRun;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il debug su un server vero con pldebugger; senza il componente la prova si salta. */
@Tag(LiveEngine.TAG)
class LiveDebugTest {
    @Test
    void siFermaEntraEsceScavalcaEContinua() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().debugger().isPresent(), "motore senza debugger");
            LiveEngine.attempt(s, "DROP FUNCTION debug_fuori()");
            LiveEngine.attempt(s, "DROP FUNCTION debug_dentro(integer)");
            LiveEngine.attempt(s, "CREATE FUNCTION debug_dentro(n integer) RETURNS integer LANGUAGE plpgsql AS $$\n"
                    + "BEGIN\n  RETURN n + 1;\nEND $$");
            LiveEngine.attempt(s, "CREATE FUNCTION debug_fuori() RETURNS integer LANGUAGE plpgsql AS $$\n"
                    + "DECLARE x integer := 1;\nBEGIN\n  x := debug_dentro(x);\n  x := x + 1;\n  RETURN x;\nEND $$");
            MetaNode node = new MetaNode(MetaKind.FUNCTION, "debug_fuori", null, "public", null, null, null, true);
            try (DebugRun run = s.debugRun(s.plugin().debugger().orElseThrow())) {
                RoutineDebugger.Target target = run.targets(node).get(30, TimeUnit.SECONDS).getFirst();
                assumeTrue(run.check(target.id()).get(30, TimeUnit.SECONDS).ready(), "pldbgapi non disponibile");
                var state = run.start(target.id(), target.callTemplate(),
                        Set.of(new RoutineDebugger.Breakpoint(target.id(), 4)), false).get(30, TimeUnit.SECONDS);
                assertEquals(4, state.stack().getFirst().line());
                state = run.step(Step.INTO).get(30, TimeUnit.SECONDS);
                assertEquals(2, state.stack().size());
                assertTrue(state.variables().stream().anyMatch(v -> v.name().equals("n") && "1".equals(v.value())));
                state = run.stepOut().get(30, TimeUnit.SECONDS);
                assertEquals(1, state.stack().size());
                state = run.step(Step.OVER).get(30, TimeUnit.SECONDS);
                assertTrue(!state.finished());
                assertTrue(run.step(Step.CONTINUE).get(30, TimeUnit.SECONDS).finished());
            }
        }
    }
}
