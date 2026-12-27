package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PreviewLinesTest {
    @Test
    void leRigheLungheSiSpezzanoSenzaPerdereNiente() {
        String breve = "SELECT '文';\n\nfine\n";
        assertEquals(breve, PreviewLines.wrapped(breve));
        String lunga = "x".repeat(PreviewLines.MAX_LINE - 1) + "😀".repeat(PreviewLines.MAX_LINE);
        String a = PreviewLines.wrapped(lunga);
        assertTrue(a.lines().allMatch(r -> r.length() <= PreviewLines.MAX_LINE));
        assertTrue(a.lines().noneMatch(r -> Character.isLowSurrogate(r.charAt(0))));
        assertEquals(lunga, a.replace("\n", ""));
    }
}
