package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScriptOutlineTest {
    @Test
    void unElementoPerIstruzioneConTipoERiga() {
        String script = "-- clienti\nselect *\nfrom clienti;\n\n@set x = 1\ncreate or replace view v as select 1;\n"
                + "insert into t values (1);";
        List<ScriptOutline.Entry> entries = ScriptOutline.of(script, SqlFlavor.POSTGRESQL);
        assertEquals(List.of("SELECT", "@SET", "CREATE VIEW", "INSERT"),
                entries.stream().map(ScriptOutline.Entry::kind).toList());
        assertEquals("select *", entries.get(0).label());
        assertEquals(List.of(1, 4, 5, 6), entries.stream().map(ScriptOutline.Entry::line).toList());
        assertEquals(script.indexOf("@set"), entries.get(1).start());
    }

    @Test
    void leRigheLungheSiAccorciano() {
        String label = ScriptOutline.label("select " + "x, ".repeat(60));
        assertEquals(ScriptOutline.MAX_LABEL, label.length());
    }
}
