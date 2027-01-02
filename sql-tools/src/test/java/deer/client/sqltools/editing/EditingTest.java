package deer.client.sqltools.editing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EditingTest {
    private static String apply(String text, LineOps.Edit e) {
        return text.substring(0, e.start()) + e.replacement() + text.substring(e.end());
    }

    @Test
    void rientroEDisfaRientroSonoInversi() {
        String text = "a\n  b\n\nc\n";
        String in = apply(text, LineOps.indent(text, 0, text.length()));
        assertEquals("    a\n      b\n\n    c\n", in);
        assertEquals(text, apply(in, LineOps.outdent(in, 0, in.length())));
    }

    @Test
    void spostaLaRigaSenzaPerdereTesto() {
        assertEquals("b\na\nc", apply("a\nb\nc", LineOps.move("a\nb\nc", 2, 2, true)));
        assertEquals("a\nc\nb", apply("a\nb\nc", LineOps.move("a\nb\nc", 2, 2, false)));
    }

    @Test
    void iBlocchiAnnidatiSiChiudonoGiusti() {
        String sql = "BEGIN IF x THEN LOOP y := CASE WHEN a THEN 1 END; END LOOP; END IF; END;";
        List<CodeBlocks.Block> blocks = CodeBlocks.find(sql, SqlFlavor.ORACLE);
        assertEquals(4, blocks.size());
        assertEquals(sql.indexOf("END IF"), CodeBlocks.jump(blocks, sql.indexOf("IF")).orElseThrow());
        assertEquals(sql.lastIndexOf("END"), CodeBlocks.jump(blocks, 0).orElseThrow());
        assertTrue(CodeBlocks.find("BEGIN; COMMIT;", SqlFlavor.POSTGRESQL).isEmpty());
    }

    @Test
    void copiaComeStringaERicavaSonoInversi() {
        String sql = "SELECT 'a''b', \"C\"\nFROM t\\u\tWHERE x = '\\n'\n";
        for (CodeStrings.Language l : CodeStrings.Language.values()) {
            assertEquals(sql, CodeStrings.fromCode("q = " + CodeStrings.toCode(sql, l) + ";"));
        }
    }

    @Test
    void parametriDeiModelliESostituzioni() {
        String body = "DROP TABLE <tabella, sysname, t>; -- <tabella, sysname, t>\nSELECT a < b, c, d > e;";
        assertEquals(1, TemplateParameters.find(body).size());
        assertTrue(TemplateParameters.fill(body, Map.of("tabella", "x")).startsWith("DROP TABLE x; -- x"));
        List<String> rules = List.of("sf=SELECT * FROM");
        assertTrue(Substitutions.at("sf", 2, rules, SqlFlavor.STANDARD).isPresent());
        assertTrue(Substitutions.at("'sf", 3, rules, SqlFlavor.STANDARD).isEmpty());
        assertTrue(Substitutions.at("-- sf", 5, rules, SqlFlavor.STANDARD).isEmpty());
    }
}
