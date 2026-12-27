package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class EditorWritingTest {
    @Test
    void laParteSqlSaltaAncheIlCommentoABloccoFraComandi() {
        String text = "@set a = 1\n/* nota\n su due righe */\n@set b = 2\nSELECT 1";
        var part = CodeLensLayer.sqlPart(text, new deer.client.sql.SqlStatement(text, 0, text.length()),
                deer.client.sql.SqlFlavor.POSTGRESQL);
        assertEquals("SELECT 1", part.orElseThrow().text());
        // Dopo l'ultimo comando il commento si esegue con la query: il testo dev'essere quello della cronologia.
        String kept = "@set a = 1\n-- nota\n/* x */ SELECT 1";
        assertEquals("/* x */ SELECT 1", CodeLensLayer.sqlPart(kept,
                new deer.client.sql.SqlStatement(kept, 0, kept.length()), deer.client.sql.SqlFlavor.POSTGRESQL)
                .orElseThrow().text());
    }

    @Test
    void laRigaSopraLIstruzioneSaltaComandiECommenti() {
        String text = "@set a = 1\n-- nota\n  SELECT 1";
        var part = CodeLensLayer.sqlPart(text, new deer.client.sql.SqlStatement(text, 0, text.length()),
                deer.client.sql.SqlFlavor.POSTGRESQL);
        assertEquals("SELECT 1", part.orElseThrow().text());
        assertEquals(text.indexOf("SELECT"), part.orElseThrow().start());
        assertEquals(true, CodeLensLayer.sqlPart("@set a = 1", new deer.client.sql.SqlStatement("@set a = 1", 0, 10),
                deer.client.sql.SqlFlavor.POSTGRESQL)
                .isEmpty());
    }
}
