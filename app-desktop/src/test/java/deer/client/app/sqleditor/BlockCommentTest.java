package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BlockCommentTest {
    private static String apply(String text, BlockComment.Edit e) {
        return text.substring(0, e.start()) + e.replacement() + text.substring(e.end());
    }

    @Test
    void commentaLaSelezione() {
        String text = "select a, b from t";
        int start = text.indexOf("b");
        BlockComment.Edit e = BlockComment.toggle(text, start - 3, start + 1);
        assertEquals("select /* a, b */ from t", apply(text, e));
    }

    @Test
    void senzaSelezioneCommentaLaRigaDelCursore() {
        String text = "select 1;\n  select 2;\nselect 3;";
        String out = apply(text, BlockComment.toggle(text, 14, 14));
        assertEquals("select 1;\n  /* select 2; */\nselect 3;", out);
    }

    @Test
    void ilSecondoComandoScommenta() {
        String text = "select a, b from t";
        BlockComment.Edit first = BlockComment.toggle(text, 7, 11);
        String commented = apply(text, first);
        BlockComment.Edit second = BlockComment.toggle(commented, first.selectionStart(), first.selectionEnd());
        assertEquals(text, apply(commented, second));
    }

    @Test
    void piuRigheVannoSuRigheProprie() {
        String text = "select a\nfrom t";
        assertEquals("/*\nselect a\nfrom t\n*/", apply(text, BlockComment.toggle(text, 0, text.length())));
    }

    @Test
    void conLACapoSelezionatoDueVolteRendeIlTestoDiPrima() {
        String text = "update t set a = 1 where b = 2 -- nota\nand id = 1;";
        BlockComment.Edit first = BlockComment.toggle(text, 0, text.indexOf("and"));
        String commented = apply(text, first);
        assertEquals("/*\nupdate t set a = 1 where b = 2 -- nota\n*/\nand id = 1;", commented);
        BlockComment.Edit second = BlockComment.toggle(commented, first.selectionStart(), first.selectionEnd());
        assertEquals(text, apply(commented, second));
        assertEquals(text.indexOf("and"), second.selectionEnd());
    }

    @Test
    void piuRigheFinoAMetaRigaDueVolteRendonoIlTestoDiPrima() {
        String text = "select a, -- nota\n'x\ny' as b from t";
        for (int end : new int[] {text.indexOf("'x") + 1, text.indexOf(" as b"), text.indexOf(" from")}) {
            BlockComment.Edit first = BlockComment.toggle(text, 7, end);
            String commented = apply(text, first);
            BlockComment.Edit second = BlockComment.toggle(commented, first.selectionStart(), first.selectionEnd());
            assertEquals(text, apply(commented, second), commented);
        }
    }

    @Test
    void scommentandoIlTestoDopoLaChiusuraNonFinisceNelCommento() {
        String text = "/*\nselect 1 -- nota\n*/where 1 = 0";
        BlockComment.Edit e = BlockComment.toggle(text, 0, text.indexOf("where"));
        assertEquals("select 1 -- nota\nwhere 1 = 0", apply(text, e));
    }

    @Test
    void selezionatoLInternoTogliIDelimitatori() {
        String text = "select /*a*/ from t";
        int a = text.indexOf('a', 7);
        assertEquals("select a from t", apply(text, BlockComment.toggle(text, a, a + 1)));
    }
}
