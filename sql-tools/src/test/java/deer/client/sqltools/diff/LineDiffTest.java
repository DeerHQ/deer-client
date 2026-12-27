package deer.client.sqltools.diff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sqltools.diff.LineDiff.Kind;
import deer.client.sqltools.diff.LineDiff.Result;
import deer.client.sqltools.diff.LineDiff.Row;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LineDiffTest {
    private static String kinds(Result r) {
        StringBuilder sb = new StringBuilder();
        for (Row row : r.rows()) {
            sb.append(switch (row.kind()) {
                case EQUAL -> '=';
                case DELETED -> '-';
                case INSERTED -> '+';
                case CHANGED -> '~';
            });
        }
        return sb.toString();
    }

    @Test
    void testiUgualiNonHannoDifferenze() {
        Result r = LineDiff.compare("a\nb\nc\n", "a\nb\nc");
        assertTrue(r.same());
        assertEquals("===", kinds(r));
    }

    @Test
    void trovaRigheTolteAggiunteECambiate() {
        Result r = LineDiff.compare("SELECT 1;\nSELECT 2;\nSELECT 3;", "SELECT 1;\nSELECT 20;\nSELECT 3;\nSELECT 4;");
        assertEquals("=~=+", kinds(r));
        assertEquals(1, r.deleted());
        assertEquals(2, r.inserted());
        Row changed = r.rows().get(1);
        assertEquals("SELECT 2;", changed.left());
        assertEquals("SELECT 20;", changed.right());
        assertEquals(1, changed.leftLine());
        assertEquals(1, changed.rightLine());
    }

    @Test
    void unTestoVuotoDaUnLatoSoloAggiunte() {
        assertEquals("++", kinds(LineDiff.compare("", "a\nb")));
        assertEquals("--", kinds(LineDiff.compare("a\nb", "")));
        assertEquals("", kinds(LineDiff.compare("", "")));
    }

    @Test
    void ilRitornoACapoDiWindowsNonContaComeDifferenza() {
        assertTrue(LineDiff.compare("a\r\nb\r\n", "a\nb\n").same());
    }

    @Test
    void ilPercorsoEMinimoERicostruisceIDueTesti() {
        Random random = new Random(7);
        for (int round = 0; round < 200; round++) {
            List<String> a = new ArrayList<>();
            List<String> b = new ArrayList<>();
            for (int i = random.nextInt(30); i > 0; i--) {
                a.add("r" + random.nextInt(6));
            }
            for (int i = random.nextInt(30); i > 0; i--) {
                b.add("r" + random.nextInt(6));
            }
            Result r = LineDiff.compare(a, b);
            List<String> left = new ArrayList<>();
            List<String> right = new ArrayList<>();
            int equal = 0;
            for (Row row : r.rows()) {
                if (row.leftLine() >= 0) {
                    left.add(row.left());
                }
                if (row.rightLine() >= 0) {
                    right.add(row.right());
                }
                if (row.kind() == Kind.EQUAL) {
                    equal++;
                }
            }
            assertEquals(a, left);
            assertEquals(b, right);
            assertEquals(lcs(a, b), equal, "non minimo al giro " + round);
        }
    }

    private static int lcs(List<String> a, List<String> b) {
        int[][] t = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                t[i][j] = a.get(i).equals(b.get(j)) ? t[i + 1][j + 1] + 1 : Math.max(t[i + 1][j], t[i][j + 1]);
            }
        }
        return t[0][0];
    }
}
