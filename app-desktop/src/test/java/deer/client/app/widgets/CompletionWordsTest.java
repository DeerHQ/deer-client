package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CompletionWordsTest {
    @Test
    void trovaLInizioDellIdentificatore() {
        assertEquals(7, CompletionWords.identifierStart("select cust", 11));
        assertEquals(2, CompletionWords.identifierStart("t.col_1$", 8));
        assertEquals(5, CompletionWords.identifierStart("a  b ", 5));
        assertEquals(0, CompletionWords.identifierStart("", 0));
    }

    @Test
    void siApreDopoUnPunto() {
        assertTrue(CompletionWords.shouldAutoActivate("select t.", 9, 3));
    }

    @Test
    void siApreDopoNCaratteriDiIdentificatore() {
        assertFalse(CompletionWords.shouldAutoActivate("select cu", 9, 3));
        assertTrue(CompletionWords.shouldAutoActivate("select cus", 10, 3));
    }

    @Test
    void nonSiApreNelMezzoDiUnaParolaNeSuiNumeri() {
        assertFalse(CompletionWords.shouldAutoActivate("select customer", 10, 3));
        assertFalse(CompletionWords.shouldAutoActivate("limit 1000", 10, 3));
        assertFalse(CompletionWords.shouldAutoActivate("a = ", 4, 1));
        assertFalse(CompletionWords.shouldAutoActivate("", 0, 1));
    }

    @Test
    void controllaCheTraDuePosizioniCiSiaSoloUnIdentificatore() {
        assertTrue(CompletionWords.onlyIdentifier("ab_1", 0, 4));
        assertTrue(CompletionWords.onlyIdentifier("ab", 1, 1));
        assertFalse(CompletionWords.onlyIdentifier("a b", 0, 3));
        assertFalse(CompletionWords.onlyIdentifier("ab", 1, 0));
    }

    @Test
    void ilGenereDiventaUnaClasseCssSicura() {
        assertEquals("completion-kind-table", CompletionPopup.kindStyle("TABLE"));
        assertEquals("completion-kind-my-kind", CompletionPopup.kindStyle("my kind"));
        assertEquals("completion-kind-other", CompletionPopup.kindStyle(null));
        assertEquals("ƒ", CompletionPopup.kindSymbol("function"));
        assertEquals("X", CompletionPopup.kindSymbol("xyz"));
    }

    @Test
    void unaPropostaConIntervalloNonValidoSiRifiuta() {
        assertThrows(IllegalArgumentException.class, () -> new CompletionItem("a", "a", "", "", 5, 2));
        CompletionItem item = new CompletionItem("a", "a", null, null, 0, 0);
        assertEquals("", item.kind());
        assertEquals("", item.detail());
    }
}
