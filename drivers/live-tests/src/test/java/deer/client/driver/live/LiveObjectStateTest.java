package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ObjectState;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** I quattro stati di un oggetto e del suo file, con la definizione che dà il server. */
@Tag(LiveEngine.TAG)
class LiveObjectStateTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String VIEW = "dc_repo_v";

    private static String definition(DatabaseSession s, MetaNode node) throws Exception {
        return s.metadata().definition(node).join().text();
    }

    @Test
    void unaModificaFattaFuoriSiVedeAlControlloSuccessivo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            String name = engine.id().equals("oracle") ? VIEW.toUpperCase(Locale.ROOT) : VIEW;
            String from = engine.id().equals("oracle") ? " FROM dual" : "";
            MetaNode node = engine.node(MetaKind.VIEW, name);
            LiveEngine.attempt(s, "DROP VIEW " + VIEW);
            try {
                s.execute("CREATE VIEW " + VIEW + " AS SELECT 1 AS n" + from, YES).join();
                String first = definition(s, node);
                String edited = first + "\n-- nel file";
                assertEquals(ObjectState.SAME, ObjectState.of(first, first, definition(s, node), first));
                assertEquals(ObjectState.FILE_CHANGED, ObjectState.of(first, first, definition(s, node), edited));
                s.execute("DROP VIEW " + VIEW, YES).join();
                s.execute("CREATE VIEW " + VIEW + " AS SELECT 2 AS n" + from, YES).join();
                assertEquals(ObjectState.DB_CHANGED, ObjectState.of(first, first, definition(s, node), first));
                assertEquals(ObjectState.BOTH_CHANGED, ObjectState.of(first, first, definition(s, node), edited));
            } finally {
                s.execute("DROP VIEW " + VIEW, YES).join();
            }
        }
    }
}
