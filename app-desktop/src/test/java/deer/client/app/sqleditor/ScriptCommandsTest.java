package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.transfer.ExportFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScriptCommandsTest {

    private static List<SqlStatement> split(String text) {
        return new SqlScriptSplitter(SqlFlavor.SQLITE).split(text);
    }

    private static List<String> texts(List<SqlStatement> statements) {
        return statements.stream().map(s -> s.text().strip()).toList();
    }

    @Test
    void iComandiSiRiconosconoSenzaBadareAlleMaiuscole() {
        assertTrue(ScriptCommands.isInclude("@include a.sql"));
        assertTrue(ScriptCommands.isInclude("@INCLUDE 'a b.sql'"));
        assertTrue(ScriptCommands.isExport("@export r.csv"));
        assertFalse(ScriptCommands.isExport("@exports r.csv"));
        assertFalse(ScriptCommands.isInclude("@set x = 1"));
        assertEquals("a b.sql", ScriptCommands.argument("@include \"a b.sql\"").orElseThrow());
        assertTrue(ScriptCommands.argument("@include").isEmpty());
    }

    @Test
    void lExportPrendeIlFormatoDallEstensioneEIlPercorsoDallaCartella(@TempDir Path dir) throws Exception {
        var t = ScriptCommands.exportTarget("@export uscita/r.CSV", dir);
        assertEquals(dir.resolve("uscita/r.CSV").toAbsolutePath().normalize(), t.file());
        assertEquals(ExportFormat.CSV, t.format());
        assertEquals(ExportFormat.XLSX, ScriptCommands.exportTarget("@export r.xlsx", dir).format());
        assertEquals(ExportFormat.JSON, ScriptCommands.exportTarget("@export r.json", dir).format());
        assertThrows(ScriptCommands.CommandException.class, () -> ScriptCommands.exportTarget("@export r.doc", dir));
        assertThrows(ScriptCommands.CommandException.class, () -> ScriptCommands.exportTarget("@export", dir));
        assertThrows(ScriptCommands.CommandException.class,
                () -> ScriptCommands.exportTarget("@export r.csv", null), "relativo senza script salvato");
        Path abs = dir.resolve("assoluto.csv").toAbsolutePath();
        assertEquals(abs, ScriptCommands.exportTarget("@export " + abs, null).file());
    }

    @Test
    void lIncludeMetteLeIstruzioniDelFileAlPostoDelComando(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("b.sql"), "SELECT 2;\nSELECT 3;\n");
        Files.createDirectories(dir.resolve("sotto"));
        Files.writeString(dir.resolve("sotto/c.sql"), "@include ../b.sql\nSELECT 4;");
        Path script = dir.resolve("a.sql");
        String text = "SELECT 1;\n@include sotto/c.sql\nSELECT 5;";
        List<SqlStatement> out = expand(split(text), script, SqlFlavor.SQLITE);
        assertEquals(List.of("SELECT 1", "SELECT 2", "SELECT 3", "SELECT 4", "SELECT 5"), texts(out));
        int at = text.indexOf("@include");
        assertEquals(at, out.get(1).start(), "le istruzioni incluse si evidenziano sul comando");
        assertEquals(at, out.get(3).start());
    }

    @Test
    void lIncludeRicorsivoSiRifiutaENominaIlGiro(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.sql"), "@include b.sql");
        Files.writeString(dir.resolve("b.sql"), "@include a.sql");
        var e = assertThrows(ScriptCommands.CommandException.class, () -> expand(
                split("@include b.sql"), dir.resolve("a.sql"), SqlFlavor.SQLITE));
        assertTrue(e.getMessage().contains("a.sql → b.sql → a.sql"), e.getMessage());
        Files.writeString(dir.resolve("s.sql"), "@include s.sql");
        assertThrows(ScriptCommands.CommandException.class, () -> expand(
                split("@include s.sql"), dir.resolve("x.sql"), SqlFlavor.SQLITE));
    }

    @Test
    void unFileMancanteOUnoScriptNonSalvatoSiDiconoChiaramente(@TempDir Path dir) {
        var missing = assertThrows(ScriptCommands.CommandException.class, () -> expand(
                split("@include manca.sql"), dir.resolve("a.sql"), SqlFlavor.SQLITE));
        assertTrue(missing.getMessage().contains("manca.sql"));
        assertThrows(ScriptCommands.CommandException.class, () -> expand(
                split("@include b.sql"), null, SqlFlavor.SQLITE));
    }

    @Test
    void gliAltriComandiRestanoAlLoroPosto(@TempDir Path dir) throws Exception {
        List<SqlStatement> out = expand(split("@set x = 1\n@export r.csv\nSELECT 1;"),
                dir.resolve("a.sql"), SqlFlavor.SQLITE);
        assertEquals(List.of("@set x = 1", "@export r.csv", "SELECT 1"), texts(out));
    }

    @Test
    void soloIComandiDeiFileInclusiPortanoLaLoroCartella(@TempDir Path dir) throws Exception {
        Path root = dir.toRealPath();
        Path sub = Files.createDirectory(root.resolve("sotto"));
        Path absolute = root.resolve("assoluto.csv");
        Files.writeString(sub.resolve("b.sql"),
                "@export r.csv\nSELECT 1;\n@export \"" + absolute + "\"\nSELECT 2;\n");
        List<SqlStatement> out = expand(split("@export r.csv\nSELECT 0;\n@include sotto/b.sql"),
                root.resolve("a.sql"), SqlFlavor.SQLITE);
        List<ScriptVariables.Command> commands = ScriptVariables.items(out, SqlFlavor.SQLITE).stream()
                .filter(ScriptVariables.Command.class::isInstance).map(ScriptVariables.Command.class::cast).toList();
        Path opened = root.resolve("aperto");
        assertEquals(opened.resolve("r.csv"), ScriptCommands.exportTarget(commands.get(0), opened).file());
        assertEquals(sub.resolve("r.csv"), ScriptCommands.exportTarget(commands.get(1), opened).file());
        assertEquals(absolute, ScriptCommands.exportTarget(commands.get(2), opened).file());
        // Lo script aperto non è salvato: il suo percorso relativo si rifiuta, quello di un file incluso no.
        assertThrows(ScriptCommands.CommandException.class,
                () -> ScriptCommands.exportTarget(commands.get(0), null));
        assertEquals(sub.resolve("r.csv"), ScriptCommands.exportTarget(commands.get(1), null).file());
    }

    @Test
    void unoScriptInclusoDaUnCollegamentoEsportaAccantoAlCollegamento(@TempDir Path dir) throws Exception {
        Path root = dir.toRealPath();
        Path shared = Files.createDirectory(root.resolve("comune"));
        Path branch = Files.createDirectory(root.resolve("filiale"));
        Path office = Files.createDirectory(root.resolve("ufficio"));
        Path real = Files.writeString(shared.resolve("report.sql"),
                "@export ordini.csv\nSELECT 1;\n@include altro.sql\n");
        Files.writeString(shared.resolve("altro.sql"), "@export altro.csv\nSELECT 2;\n");
        try {
            Files.createSymbolicLink(branch.resolve("report.sql"), real);
            Files.createSymbolicLink(office.resolve("report.sql"), real);
        } catch (java.io.IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("collegamenti simbolici non disponibili: " + e);
            return;
        }
        List<Path> files = new ArrayList<>();
        for (ScriptVariables.Item item : ScriptVariables.items(expand(
                split("@include filiale/report.sql\n@include ufficio/report.sql"), root.resolve("a.sql"),
                SqlFlavor.SQLITE), SqlFlavor.SQLITE)) {
            if (item instanceof ScriptVariables.Command c) {
                files.add(ScriptCommands.exportTarget(c, root).file());
            }
        }
        // Un @include dentro il file collegato parte ancora dalla cartella vera.
        assertEquals(List.of(branch.resolve("ordini.csv"), shared.resolve("altro.csv"),
                office.resolve("ordini.csv"), shared.resolve("altro.csv")), files);
    }

    private static List<SqlStatement> expand(List<SqlStatement> statements, Path script, SqlFlavor flavor)
            throws ScriptCommands.CommandException {
        return ScriptCommands.expandIncludes(statements, script, flavor, Files::readString);
    }
}
