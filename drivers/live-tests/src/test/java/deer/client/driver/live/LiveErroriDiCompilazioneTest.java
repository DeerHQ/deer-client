package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.CompileError;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Gli errori di un oggetto Oracle non valido portano alla riga giusta del testo mostrato. */
@Tag(LiveEngine.TAG)
class LiveErroriDiCompilazioneTest {
    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static void check(DatabaseSession s, MetaKind kind, String name, String... wrong)
            throws Exception {
        String schema = s.metadata().read(c -> c.getSchema()).join();
        MetaNode node = new MetaNode(kind, name, null, schema, null, null, "", true);
        String source = s.metadata().definition(node).join().text().strip() + "\n";
        List<CompileError> errors = s.metadata().read(c -> s.plugin().compileErrors(c, node, source)).join();
        assertFalse(errors.isEmpty(), source);
        String[] lines = source.split("\n", -1);
        for (String text : wrong) {
            assertTrue(errors.stream().anyMatch(e -> e.line() > 0 && e.line() <= lines.length
                    && lines[e.line() - 1].contains(text)), text + " " + errors + "\n" + source);
        }
    }

    @Test
    void ogniErrorePortaAllaSuaRiga() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "solo Oracle");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE dc_err_tabella");
            run(s, "CREATE TABLE dc_err_tabella (id NUMBER)");
            try {
                run(s, "CREATE OR REPLACE PROCEDURE dc_err_proc IS\nBEGIN\n  manca_uno;\n  NULL;\n  manca_due;\nEND;");
                check(s, MetaKind.PROCEDURE, "DC_ERR_PROC", "manca_uno", "manca_due");
                run(s, "CREATE OR REPLACE TRIGGER dc_err_trigger\nBEFORE INSERT ON dc_err_tabella\nFOR EACH ROW\nBEGIN\n"
                        + "  NULL;\n  manca_tre;\nEND;");
                check(s, MetaKind.TRIGGER, "DC_ERR_TRIGGER", "manca_tre");
                var bad = s.metadata().read(c -> s.plugin().invalidObjects(c, null)).join();
                assertTrue(bad.stream().anyMatch(o -> o.node().name().equals("DC_ERR_PROC")), bad.toString());
                run(s, "CREATE OR REPLACE PROCEDURE dc_err_proc IS\nBEGIN\n  NULL;\nEND;");
                MetaNode node = new MetaNode(MetaKind.PROCEDURE, "DC_ERR_PROC", null,
                        s.metadata().read(c -> c.getSchema()).join(), null, null, "", true);
                assertEquals(List.of(), s.metadata().read(c -> s.plugin().compileErrors(c, node, "")).join());
            } finally {
                LiveEngine.attempt(s, "DROP PROCEDURE dc_err_proc");
                LiveEngine.attempt(s, "DROP TABLE dc_err_tabella");
            }
        }
    }
}
