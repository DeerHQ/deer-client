package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResultNamesTest {

    /** I nomi delle istruzioni SQL di uno script, come li vede chi le esegue. */
    private static List<String> names(String script) {
        return names(ResultNames.attach(new SqlScriptSplitter(SqlFlavor.SQLITE).split(script), script));
    }

    private static List<String> names(List<SqlStatement> statements) {
        List<String> out = new ArrayList<>();
        for (ScriptVariables.Item item : ScriptVariables.items(statements, SqlFlavor.SQLITE)) {
            if (item instanceof ScriptVariables.Sql(SqlStatement s)) {
                out.add(String.valueOf(s.resultName()));
            }
        }
        return out;
    }

    @Test
    void ogniQueryPrendeIlNomeScrittoSopra() {
        assertEquals(List.of("Clienti attivi", "null", "Ordini"),
                names("-- @name Clienti attivi\nSELECT 1;\n\nSELECT 2;\n--@NAME   Ordini  \r\nSELECT 3;"));
    }

    @Test
    void ilNomePuoStareTraAltriCommentiEValeIlPiuVicino() {
        assertEquals(List.of("B"), names("-- nota\n-- @name A\n  -- @name B\n-- altra nota\n  SELECT 1"));
    }

    @Test
    void unaRigaVuotaStaccaIlNome() {
        assertEquals(List.of("null"), names("-- @name Vecchia\n-- SELECT 1;\n\nSELECT 2"));
    }

    @Test
    void ilNomeNonPassaAllaQueryDopo() {
        assertEquals(List.of("A", "null"), names("-- @name A\nSELECT 1; SELECT 2"));
        assertEquals(List.of("A", "null"), names("-- @name A\nUPDATE t SET x = 1;\nSELECT 2"));
        assertEquals(List.of("null"), names("-- @name A\n@set x = 1\nSELECT 1"));
    }

    @Test
    void unCommentoNormaleOSenzaNomeNonCambiaNulla() {
        assertEquals(List.of("null"), names("-- @name\nSELECT 1"));
        assertEquals(List.of("null"), names("-- @name   \nSELECT 1"));
        assertEquals(List.of("null"), names("-- @names A\nSELECT 1"));
        assertEquals(List.of("null"), names("-- il nome @name A\nSELECT 1"));
        assertEquals(List.of("null"), names("SELECT 1"));
        assertEquals(List.of("null"), names("\nSELECT 1"));
        assertEquals(List.of("null"), names("\n\n  SELECT 1"));
    }

    @Test
    void dopoUnComandoIlNomeSiLeggeDalTestoDellIstruzione() {
        assertEquals(List.of("A"), names("@set x = 1\n-- @name A\nSELECT ${x}"));
    }

    @Test
    void unaSelezioneCheCominciaDalCommentoHaIlNome() {
        assertEquals("A", ResultNames.leading("-- @name A\nSELECT 1"));
        assertNull(ResultNames.leading("-- @name A\n\nSELECT 1"));
        assertNull(ResultNames.leading("SELECT 1\n-- @name A"));
    }

    @Test
    void leIstruzioniInclusePortanoIlLoroNome(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("b.sql"), "-- @name Dal file\nSELECT 2;\nSELECT 3;");
        String script = "-- @name Fuori\n@include b.sql\n-- @name Dopo\nSELECT 4;";
        List<SqlStatement> split = ResultNames.attach(new SqlScriptSplitter(SqlFlavor.SQLITE).split(script), script);
        assertEquals(List.of("Dal file", "null", "Dopo"), names(ScriptCommands.expandIncludes(split,
                dir.resolve("a.sql"), SqlFlavor.SQLITE, Files::readString)));
    }
}
