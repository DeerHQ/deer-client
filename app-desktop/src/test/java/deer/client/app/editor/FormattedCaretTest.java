package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import deer.client.sqltools.SqlFormatter;
import org.junit.jupiter.api.Test;

class FormattedCaretTest {
    private static final String SQL = "select c.nome,sum(o.importo) from clienti c join ordini o on "
            + "o.cliente_id=c.id where c.nome is not null and c.citta='a  b' group by c.nome -- fine";

    private static String at(String text, int caret) {
        return text.substring(0, caret) + "|" + text.substring(caret);
    }

    @Test
    void il_cursore_resta_sulla_stessa_parola_ovunque_sia() {
        String after = new SqlFormatter().format(SQL, SqlFlavor.POSTGRESQL);
        for (int i = 0; i < SQL.length(); i++) {
            if (Character.isWhitespace(SQL.charAt(i)) || i > 0 && !Character.isLetterOrDigit(SQL.charAt(i))) {
                continue;
            }
            int caret = FormattedCaret.map(SQL, i, after);
            assertEquals(Character.toLowerCase(SQL.charAt(i)), Character.toLowerCase(after.charAt(caret)),
                    at(SQL, i) + " → " + at(after, caret));
        }
    }

    @Test
    void in_mezzo_a_una_parola_resta_fra_le_stesse_lettere() {
        String after = "SELECT a\nFROM t\nWHERE a IS NOT NULL";
        String before = "select a from t where a is not null";
        assertEquals(after.indexOf("NOT") + 1, FormattedCaret.map(before, before.indexOf("not") + 1, after));
    }

    @Test
    void alla_fine_di_una_parola_resta_alla_fine() {
        assertEquals("a".length(), FormattedCaret.map("a from t", 1, "a\nFROM t"));
        assertEquals("a".length(), FormattedCaret.map("a=b", 1, "a = b"));
        assertEquals("a = ".length(), FormattedCaret.map("a=b", 2, "a = b"));
        assertEquals("a,\n    ".length(), FormattedCaret.map("a,b", 2, "a,\n    b"));
    }

    @Test
    void inizio_e_fine_del_testo_restano_inizio_e_fine() {
        assertEquals(0, FormattedCaret.map("select 1", 0, "SELECT 1"));
        assertEquals("SELECT\n  1".length(), FormattedCaret.map("select   1", 10, "SELECT\n  1"));
        assertEquals(0, FormattedCaret.map("   ", 3, ""));
        assertEquals("a;\n\n".length(), FormattedCaret.map("a;  b", 4, "a;\n\nb"));
    }

    @Test
    void dentro_una_stringa_gli_spazi_contano() {
        assertEquals("X = 'a ".length(), FormattedCaret.map("x='a  b'", 4 + 1, "X = 'a  b'"));
    }
}
