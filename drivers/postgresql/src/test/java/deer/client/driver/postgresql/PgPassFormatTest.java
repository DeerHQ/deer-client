package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Explanation;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Il file delle password di libpq: escape, commenti, jolly e righe sbagliate. Le password sono finte. */
class PgPassFormatTest {
    private final PgPassFormat format = new PgPassFormat("postgresql");

    private static String finta(int n) {
        return "finta" + n;
    }

    @Test
    void leVociDiventanoPasswordConIJolly() throws IOException {
        String text = "# commento\n"
                + "db.local:5432:negozio:ada:" + finta(1) + "\n"
                + "\n"
                + "*:*:*:bob:" + finta(2) + "\r\n";
        List<ImportedConnection> list = format.parse(text);
        assertEquals(2, list.size());
        ImportedConnection first = list.getFirst();
        assertEquals("db.local", first.host());
        assertEquals(5432, first.port());
        assertEquals("negozio", first.database());
        assertEquals("ada", first.user());
        assertEquals(finta(1), first.password().reveal());
        assertEquals("postgresql", first.pluginId());
        ImportedConnection all = list.get(1);
        assertTrue(ImportedConnection.wildcard(all.host()));
        assertEquals(-1, all.port());
        assertTrue(ImportedConnection.wildcard(all.database()));
        assertEquals(finta(2), all.password().reveal());
        assertTrue(first.notes().isEmpty());
        assertTrue(!list.toString().contains("finta"), "la password non compare mai nel testo della voce");
    }

    @Test
    void gliEscapeDeiDuePuntiEDellaBarraSiTolgono() throws IOException {
        String password = "a:b\\c" + finta(3);
        String escaped = password.replace("\\", "\\\\").replace(":", "\\:");
        var list = format.parse("h\\:6:5433:d\\\\b:u:" + escaped + "\n");
        assertEquals("h:6", list.getFirst().host());
        assertEquals("d\\b", list.getFirst().database());
        assertEquals(password, list.getFirst().password().reveal());
    }

    @Test
    void lePasswordFinisconoAlPrimoDuePuntiSenzaEscape() {
        assertEquals(List.of("h", "1", "d", "u", "pw"), PgPassFormat.split("h:1:d:u:pw:resto:ignorato"));
    }

    @Test
    void unaRigaSbagliataSiSaltaConUnaNota() throws IOException {
        String text = "solo:tre:campi\n"
                + "h:porta:d:u:" + finta(4) + "\n"
                + "h:70000:d:u:" + finta(5) + "\n"
                + "h:5432:d:u:" + finta(6) + "\n"
                + "x".repeat(PgPassFormat.MAX_LINE + 1) + "\n";
        var list = format.parse(text);
        assertEquals(1, list.size());
        List<String> notes = list.getFirst().notes().stream().map(Explanation::message).toList();
        assertEquals(4, notes.size(), notes.toString());
        assertTrue(notes.get(0).startsWith("Riga 1 saltata"));
        assertTrue(notes.get(1).contains("porta"));
        assertTrue(notes.get(3).contains("troppo lunga"));
    }

    @Test
    void unFileSenzaVociValideEUnErrore() {
        var e = assertThrows(IOException.class, () -> format.parse("questo non è un pgpass\nnemmeno questo\n"));
        assertTrue(e.getMessage().startsWith("Nessuna voce valida"));
    }

    @Test
    void unFileVuotoOSoloCommentiNonHaVoci() throws IOException {
        assertEquals(List.of(), format.parse(""));
        assertEquals(List.of(), format.parse("# solo un commento\n\n"));
        assertEquals(List.of(), format.parse(null));
    }

    @Test
    void unFileBinarioOEnormeSiRifiuta() {
        assertThrows(IOException.class, () -> format.parse("h:1:d:u:p\0\u0001ÿ"));
        assertThrows(IOException.class, () -> format.parse("a".repeat(PgPassFormat.MAX_CONTENT + 1)));
    }

    @Test
    void laPosizioneDipendeDalSistemaEDaPgpassfile() {
        Path home = Path.of("casa");
        Map<String, String> none = Map.of();
        assertEquals(home.resolve(".pgpass"), PgPassFormat.defaultLocation(home, "Linux", none::get).orElseThrow());
        assertEquals(home.resolve("AppData").resolve("Roaming").resolve("postgresql").resolve("pgpass.conf"),
                PgPassFormat.defaultLocation(home, "Windows 11", none::get).orElseThrow());
        Map<String, String> appData = Map.of("APPDATA", "roaming");
        assertEquals(Path.of("roaming", "postgresql", "pgpass.conf"),
                PgPassFormat.defaultLocation(home, "Windows 11", appData::get).orElseThrow());
        Map<String, String> explicit = Map.of("PGPASSFILE", "altro/file");
        assertEquals(Path.of("altro/file"), PgPassFormat.defaultLocation(home, "Mac OS X", explicit::get).orElseThrow());
    }

    @Test
    void ilFormatoSiPresentaComeFileDiPassword() {
        assertEquals("pgpass", format.id());
        assertTrue(format.filePatterns().contains(".pgpass"));
    }
}
