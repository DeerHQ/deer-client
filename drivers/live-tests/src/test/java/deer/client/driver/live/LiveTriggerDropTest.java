package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger della cartella del navigator, sul motore vero. Solo PostgreSQL. */
@Tag(LiveEngine.TAG)
class LiveTriggerDropTest {
    @Test
    void ilDropScrittoDalNavigatorToglieIlTrigger() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE dc_trg_conti");
            LiveEngine.attempt(s, "DROP FUNCTION dc_trg_tocca()");
            run(s, "CREATE TABLE dc_trg_conti (id INTEGER PRIMARY KEY)");
            run(s, "CREATE FUNCTION dc_trg_tocca() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NEW; END'");
            run(s, "CREATE TRIGGER dc_trg BEFORE UPDATE ON dc_trg_conti FOR EACH ROW EXECUTE FUNCTION dc_trg_tocca()");
            try {
                assertEquals(1, triggers(s).size());
                run(s, s.plugin().dropSql(triggers(s).getFirst(), false));
                assertEquals(List.of(), triggers(s));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_trg_conti");
                LiveEngine.attempt(s, "DROP FUNCTION dc_trg_tocca()");
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<MetaNode> triggers(DatabaseSession s) throws Exception {
        ObjectFolder folder = s.plugin().extraFolders().stream()
                .filter(f -> f.kind() == MetaKind.TRIGGER).findFirst().orElseThrow();
        MetaNode node = new MetaNode(MetaKind.FOLDER, folder.label().message(), null, "public", null,
                MetaKind.TRIGGER, folder.sql(), false);
        return s.metadata().children(node).join().stream().filter(n -> n.name().equals("dc_trg")).toList();
    }
}
