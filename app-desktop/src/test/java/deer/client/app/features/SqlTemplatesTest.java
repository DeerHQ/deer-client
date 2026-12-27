package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SqlTemplates.Expansion;
import deer.client.app.features.SqlTemplates.Placeholder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlTemplatesTest {
    @TempDir
    Path dir;

    @Test
    void selSiEspandeConIlCursorePrimaDelPuntoEVirgola() {
        SqlTemplates t = new SqlTemplates(dir);
        Expansion e = t.expand("sel", Map.of("table", "clienti")).orElseThrow();
        assertEquals("SELECT * FROM clienti;", e.text());
        assertEquals("SELECT * FROM clienti".length(), e.cursor());
        assertEquals(List.of(), e.placeholders());
    }

    @Test
    void leVariabiliSenzaValoreRestanoComeSegnaposto() {
        Expansion e = SqlTemplates.expandText("SELECT * FROM ${table}\nWHERE ${column} = ${cursor};", Map.of());
        assertEquals("SELECT * FROM table\nWHERE column = ;", e.text());
        assertEquals(List.of(new Placeholder("table", 14, 19), new Placeholder("column", 26, 32)),
                e.placeholders());
        assertEquals(35, e.cursor());
    }

    @Test
    void senzaCursoreIlCursoreVaInFondoEDoppioDollaroEUnDollaro() {
        Expansion e = SqlTemplates.expandText("SELECT '$$x' ${", Map.of());
        assertEquals("SELECT '$x' ${", e.text());
        assertEquals(e.text().length(), e.cursor());
    }

    @Test
    void lAbbreviazioneNonDistingueMaiuscoleEQuellaSconosciutaNonSiEspande() {
        SqlTemplates t = new SqlTemplates(dir);
        assertTrue(t.expand("SEL").isPresent());
        assertFalse(t.expand("nessuno").isPresent());
        assertFalse(t.expand(null).isPresent());
    }

    @Test
    void iPredefinitiHannoNomiUniciEUnCursore() {
        List<SqlTemplate> defaults = SqlTemplates.defaults();
        assertEquals(List.of(), SqlTemplates.problems(defaults));
        for (String name : List.of("sel", "selw", "ins", "upd", "del", "cnt", "join", "grp", "cte", "case",
                "exists")) {
            assertTrue(defaults.stream().anyMatch(d -> d.name().equals(name)), name);
        }
        for (SqlTemplate d : defaults) {
            assertTrue(d.text().contains("${cursor}"), d.name());
        }
    }

    @Test
    void iModelliSalvatiSiRileggonoDalFile() throws Exception {
        SqlTemplates t = new SqlTemplates(dir);
        t.setAll(List.of(new SqlTemplate("top", "prime righe", "SELECT * FROM ${table} LIMIT 10${cursor};")));
        t.save();
        assertTrue(Files.exists(dir.resolve(SqlTemplates.FILE_NAME)));
        SqlTemplates again = new SqlTemplates(dir);
        assertEquals(t.all(), again.all());
        again.resetDefaults();
        assertEquals(SqlTemplates.defaults().size(), again.all().size());
    }

    @Test
    void unFileIlleggibileLasciaIPredefiniti() throws Exception {
        Files.writeString(dir.resolve(SqlTemplates.FILE_NAME), "{non è json");
        assertEquals(SqlTemplates.defaults(), new SqlTemplates(dir).all());
    }

    @Test
    void nomiVuotiConSpaziORipetutiSonoProblemi() {
        List<SqlTemplate> list = List.of(new SqlTemplate("a", "", "x"), new SqlTemplate("A", "", "y"),
                new SqlTemplate("", "", "z"), new SqlTemplate("a b", "", "w"));
        assertEquals(3, SqlTemplates.problems(list).size());
    }
}
