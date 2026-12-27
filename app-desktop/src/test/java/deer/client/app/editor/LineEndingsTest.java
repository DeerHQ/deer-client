package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlStatement;
import java.util.List;
import org.junit.jupiter.api.Test;

class LineEndingsTest {
    private static final String FILE = "UPDATE t SET n=1 WHERE c='A\r\nB';\r\nUPDATE t SET n=2 WHERE c='A\rB';\nSELECT 1;\r\n";

    private static String editor(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    @Test
    void rimetteGliACapoDiPartenza() {
        assertNull(LineEndings.of("a\nb"));
        LineEndings endings = LineEndings.of(FILE);
        assertEquals(FILE, endings.restore(editor(FILE)));
        assertEquals("-- x\r\n" + FILE, endings.restore("-- x\n" + editor(FILE)));
    }

    @Test
    void leIstruzioniTengonoIlTestoDelLetterale() {
        String edited = editor(FILE);
        String statement = "UPDATE t SET n=2 WHERE c='A\nB'";
        int start = edited.indexOf(statement);
        SqlStatement restored = LineEndings.of(FILE)
                .restore(List.of(new SqlStatement(statement, start, start + statement.length())), edited).getFirst();
        assertEquals("UPDATE t SET n=2 WHERE c='A\rB'", restored.text());
        assertEquals(start, restored.start());
    }

    /** Con righe ripetute il lavoro cresce con il testo, non con il suo quadrato. */
    @Test
    void leRigheRipetuteNonSiRicopianoPerOgniRiga() {
        String file = "SELECT 1;\r\n".repeat(20_000);
        LineEndings endings = LineEndings.of(file);
        String edited = "-- inizio\n" + editor(file) + "SELECT 42;";
        var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        String restored = endings.restore(edited);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertEquals("-- inizio\r\n" + file + "SELECT 42;", restored);
        // Una copia delle occorrenze per riga ne allocherebbe più di un gigabyte.
        assertTrue(allocated < 200_000_000L, "byte allocati: " + allocated);
    }

    /** Gli a capo sostituiti spariscono con il testo, quelli incollati restano i propri. */
    @Test
    void sostituendoTuttoValgonoGliACapoIncollati() {
        List<String> separators = List.of("\r\n", "\n", "\r");
        for (String old : separators) {
            String file = "-- Origine" + old + "SELECT 42;";
            for (String pasted : separators) {
                String clip = "UPDATE t SET n=1" + pasted + "WHERE c='A" + pasted + "B';";
                assertEquals(clip, LineEndings.replace(file, 0, editor(file).length(), clip));
            }
        }
    }

    @Test
    void sostituendoUnaParteIlRestoTieneISuoi() {
        int start = editor(FILE).indexOf("SELECT 1");
        String written = LineEndings.replace(FILE, start, start + "SELECT 1".length(), "SELECT\r2");
        assertEquals(FILE.replace("SELECT 1", "SELECT\r2"), written);
        assertEquals(written, LineEndings.of(written).restore(editor(written)));
        assertEquals("A\r\nB", LineEndings.part(FILE, editor(FILE).indexOf("A\nB"), editor(FILE).indexOf("A\nB") + 3));
    }

    /** Una riga scritta dopo l'incolla non prende il «\r» di un letterale: un commento non finirebbe lì. */
    @Test
    void leRigheScritteDopoUnIncollaNonPrendonoIlSoloCr() {
        String clip = "UPDATE t SET n=1 WHERE c='A\rB';";
        assertEquals("-- nota\n" + clip, LineEndings.pasted(null, "", clip).restore("-- nota\n" + editor(clip)));
        String crlf = "SELECT 1;\r\n" + clip;
        assertEquals("-- nota\r\n" + crlf, LineEndings.pasted(LineEndings.of("SELECT 1;\r\n"), "SELECT 1;\r\n", crlf)
                .restore("-- nota\n" + editor(crlf)));
        String lf = "SELECT 1;\nUPDATE t SET n=1\r\nWHERE c='A\r\nB';";
        assertEquals("-- nota\n" + lf, LineEndings.pasted(null, "SELECT 1;\n", lf).restore("-- nota\n" + editor(lf)));
        assertNull(LineEndings.pasted(LineEndings.of(FILE), "", "a\nb"));
    }

    @Test
    void unRitornoACapoEUnaNuovaRigaNonDiventanoUnoSolo() {
        assertEquals("a\r\rb", LineEndings.replace("a\r", 2, 2, "\nb"));
        assertEquals("a\r\rb", LineEndings.replace("x\nb", 0, 1, "a\r"));
    }

    @Test
    void conPiuCursoriOgniFrammentoTieneISuoi() {
        String written = "a x\r\nb x\rc";
        var changes = List.of(new deer.client.app.sqleditor.MultiEdit.Change(6, 7, "2\n2"),
                new deer.client.app.sqleditor.MultiEdit.Change(2, 3, "1\r1"));
        assertEquals("a 1\r1\r\nb 2\n2\rc", LineEndings.replace(written, changes));
    }
}
