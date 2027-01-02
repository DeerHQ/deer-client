package deer.client.analysis.codescan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CodeScannerTest {
    @Test
    void righeLinguaggiEConfronto() {
        var java = CodeScanner.extract("A.java", "// \"select x from y\"\nString a = \"SELECT * FROM t\";\n"
                + "String b = \"SELECT a FROM t WHERE id = \" + id;");
        assertEquals(List.of(2, 3), java.stream().map(CodeScanner.Query::line).toList());
        assertEquals(CodeScanner.Level.INCOMPLETE, java.get(1).level());
        assertEquals("select-star", java.getFirst().reason());
        assertEquals(1, CodeScanner.extract("p.cbl", "EXEC SQL SELECT A INTO :B FROM T END-EXEC.").size());
        assertEquals(1, CodeScanner.extract("m.xml", "<select id=\"a\">SELECT a FROM t</select>").size());

        var before = new CodeScanner.Result(java, List.of());
        var after = new CodeScanner.Result(CodeScanner.extract("A.java", "x = \"SELECT b FROM t\";"), List.of());
        assertEquals(2, ScanReport.compare(before, after).size());
        assertEquals(before, ScanReport.read(ScanReport.save(before)));
    }
}
