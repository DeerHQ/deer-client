package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TextPagesTest {
    private static String joined(TextPages pages) {
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < pages.count(); i++) {
            all.append(pages.part(i));
        }
        return all.toString();
    }

    @Test
    void unTestoBreveEUnaParteSola() {
        TextPages pages = TextPages.of("uno\r\ndue");
        assertEquals(1, pages.count());
        // L'area toglie i ritorni a capo: le posizioni si contano senza.
        assertEquals("uno\ndue", pages.shown(0).text());
        assertFalse(pages.shown(0).folded());
        assertEquals(1, TextPages.of("").count());
    }

    @Test
    void unaRigaLungaSempliceNonSiSpezzaPerLaVista() {
        String text = "c".repeat(100_000) + " città 東京";
        TextPages pages = TextPages.of(text);
        assertEquals(1, pages.count());
        assertEquals(text, pages.shown(0).text());
    }

    @Test
    void lePartiRicompongonoIlTestoEFinisconoDopoUnACapo() {
        String text = "Caffè e tè. 東京 👩🏾‍🔧 e\u0300 🔢\r\n".repeat(5_000);
        TextPages pages = TextPages.of(text);
        assertTrue(pages.count() > 1);
        assertEquals(text, joined(pages));
        for (int i = 0; i < pages.count(); i++) {
            assertTrue(pages.part(i).length() <= TextPages.COMPLEX_PART_CHARS);
            assertTrue(pages.part(i).endsWith("\r\n"));
            assertFalse(pages.shown(i).folded());
        }
    }

    @Test
    void troppeRigheSiDividono() {
        String text = "x\n".repeat(TextPages.PART_LINES * 2);
        TextPages pages = TextPages.of(text);
        assertEquals(2, pages.count());
        assertEquals(text, joined(pages));
    }

    @Test
    void unaRigaComplessaLunghissimaSiSpezzaSenzaDividereICaratteri() {
        String text = "👩🏾‍🔧e\u0300".repeat(5_000);
        TextPages pages = TextPages.of(text);
        assertTrue(pages.count() > 1);
        assertEquals(text, joined(pages));
        for (int i = 0; i < pages.count(); i++) {
            assertTrue(pages.shown(i).folded());
            for (String line : pages.shown(i).text().split("\n")) {
                assertTrue(line.length() <= TextPages.COMPLEX_LINE_CHARS);
                assertFalse(Character.isLowSurrogate(line.charAt(0)));
                assertTrue(line.charAt(0) != '\u200D' && line.charAt(0) != '\u0300');
            }
            assertEquals(pages.part(i), pages.shown(i).plain());
        }
    }

    @Test
    void sostituireUnaParteLasciaLeAltre() {
        String text = "a\n".repeat(TextPages.PART_LINES) + "fine";
        TextPages pages = TextPages.of(text);
        assertEquals("a\n".repeat(TextPages.PART_LINES) + "nuova", pages.with(1, "nuova"));
    }

    @Test
    void unEmojiInFondoNonRimpicciolisceLePartiSemplici() {
        String text = "riga semplice\n".repeat(4_000) + "👩🏾‍🔧";
        TextPages pages = TextPages.of(text);
        assertEquals(2, pages.count());
        assertEquals("👩🏾‍🔧", pages.part(1));
        assertEquals(text, joined(pages));
    }

    @Test
    void modificareUnaRigaSpezzataNonAggiungeACapo() {
        String text = "👩🏾‍🔧 caffè ".repeat(100);
        FoldedText shown = TextPages.of(text).shown(0);
        assertTrue(shown.folded());
        int fold = shown.text().indexOf('\n');
        // Si scrive prima del primo a capo aggiunto, poi si mette un a capo vero proprio lì.
        shown.edited("nuovo " + shown.text());
        assertEquals("nuovo " + text, shown.plain());
        int at = fold + "nuovo ".length();
        shown.edited(shown.text().substring(0, at) + "\n" + shown.text().substring(at));
        assertEquals("nuovo " + text.substring(0, fold) + "\n" + text.substring(fold), shown.plain());
        assertEquals(text.substring(fold - 3, fold), shown.plain(at - 3, at));
    }

    @Test
    void cancellareUnTrattoConUnACapoAggiuntoToglieSoloIlTratto() {
        String text = "👩🏾‍🔧 caffè ".repeat(100);
        FoldedText shown = TextPages.of(text).shown(0);
        int fold = shown.text().indexOf('\n');
        shown.edited(shown.text().substring(0, fold - 2) + shown.text().substring(fold + 3));
        assertEquals(text.substring(0, fold - 2) + text.substring(fold + 2), shown.plain());
        shown.edited("");
        assertEquals("", shown.plain());
    }
}
