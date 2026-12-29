package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SqlTemplates.Expansion;
import deer.client.app.features.SqlTemplates.Placeholder;
import java.io.IOException;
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
    void leModificheFatteFuoriRestanoInsiemeAQuelleDiQui() throws Exception {
        SqlTemplate one = new SqlTemplate("uno", "", "SELECT 1");
        SqlTemplate two = new SqlTemplate("due", "", "SELECT 2");
        SqlTemplates here = new SqlTemplates(dir);
        here.setAll(List.of(one, two));
        here.save();
        SqlTemplates elsewhere = new SqlTemplates(dir);
        SqlTemplate balance = new SqlTemplate("saldo", "", "SELECT 4821;");
        SqlTemplate changed = new SqlTemplate("uno", "", "SELECT 11");
        elsewhere.setAll(List.of(changed, two, balance));
        elsewhere.save();

        // Senza modifiche il file resta com'è; con una modifica si aggiunge solo quella.
        here.save();
        assertEquals(List.of(changed, two, balance), new SqlTemplates(dir).all());
        SqlTemplate edited = new SqlTemplate("due", "", "SELECT 22");
        here.setAll(List.of(changed, edited, balance));
        here.save();
        assertEquals(List.of(changed, edited, balance), new SqlTemplates(dir).all());
    }

    @Test
    void unFileTroncatoODiUnaVersionePiuRecenteNonSiSovrascrive() throws Exception {
        Path file = dir.resolve(SqlTemplates.FILE_NAME);
        String template = "\"templates\":[{\"name\":\"saldo\",\"description\":\"\",\"text\":\"SELECT 4821;\"}]";
        for (String kept : List.of("{\"format\":1," + template,
                "{\"format\":2,\"note\":\"Conservare\"," + template + "}")) {
            Files.writeString(file, kept);
            SqlTemplates t = new SqlTemplates(dir);
            t.setAll(List.of(new SqlTemplate("mio", "", "SELECT 1")));
            IOException refused = assertThrows(IOException.class, t::save);
            assertTrue(refused.getMessage().contains(file.toString()), refused.getMessage());
            assertEquals(kept, Files.readString(file));
            assertEquals("mio", t.all().getFirst().name());
        }
    }

    @Test
    void nomiVuotiConSpaziORipetutiSonoProblemi() {
        List<SqlTemplate> list = List.of(new SqlTemplate("a", "", "x"), new SqlTemplate("A", "", "y"),
                new SqlTemplate("", "", "z"), new SqlTemplate("a b", "", "w"));
        assertEquals(3, SqlTemplates.problems(list).size());
    }
}
