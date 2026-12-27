package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class BracketMatcherTest {
    private static final SqlFlavor PG = SqlFlavor.POSTGRESQL;

    @Test
    void trovaLaChiusaDopoLaParentesiAperta() {
        String sql = "select count(*) from t where a in (1, (2))";
        int open = sql.indexOf("(1");
        var pair = BracketMatcher.at(sql, open + 1, PG).orElseThrow();
        assertEquals(open, pair.open());
        assertEquals(sql.length() - 1, pair.close());
        assertTrue(pair.matched());
    }

    @Test
    void trovaLApertaPrimaDellaParentesiChiusa() {
        String sql = "select count(*) from t";
        var pair = BracketMatcher.at(sql, sql.indexOf(')') + 1, PG).orElseThrow();
        assertEquals(sql.indexOf('('), pair.open());
    }

    @Test
    void leParentesiInStringheECommentiNonContano() {
        String sql = "select f('(', x /* ) */) from t";
        int open = sql.indexOf("f(") + 1;
        var pair = BracketMatcher.at(sql, open, PG).orElseThrow();
        assertEquals(sql.lastIndexOf(')'), pair.close());
        assertTrue(BracketMatcher.at(sql, sql.indexOf("'(") + 2, PG).isEmpty());
    }

    @Test
    void unaParentesiSenzaCompagnaNonCorrisponde() {
        var pair = BracketMatcher.at("select (1", 8, PG).orElseThrow();
        assertEquals(-1, pair.close());
        assertFalse(pair.matched());
    }

    @Test
    void lontanoDalleParentesiNonTrovaNulla() {
        assertTrue(BracketMatcher.at("select 1", 3, PG).isEmpty());
    }

    @Test
    void nelTrattoDiUnaIstruzioneLaCoppiaELaStessaDelTestoIntero() {
        String first = "select '(' from a;\n";
        String second = "select f(x, (1)) from t";
        String sql = first + second + ";\nselect ) from b;";
        int from = first.length();
        int to = from + second.length();
        for (int caret = from; caret <= to; caret++) {
            assertEquals(BracketMatcher.at(second, caret - from, PG).map(p -> new BracketMatcher.Pair(
                    p.open() < 0 ? -1 : p.open() + from, p.close() < 0 ? -1 : p.close() + from, p.matched())),
                    BracketMatcher.in(sql, from, to, caret, PG), "cursore " + caret);
        }
    }

    @Test
    void laCompagnaNonSiCercaInUnaltraIstruzione() {
        String sql = "select (1;\nselect 2);";
        var pair = BracketMatcher.in(sql, 0, sql.indexOf(';'), sql.indexOf('(') + 1, PG).orElseThrow();
        assertEquals(sql.indexOf('('), pair.open());
        assertEquals(-1, pair.close());
        assertFalse(pair.matched());
        // Fuori dal tratto non c'è nulla da cercare.
        assertTrue(BracketMatcher.in(sql, 0, sql.indexOf(';'), sql.length() - 1, PG).isEmpty());
    }

    @Test
    void riconosceLeParentesi() {
        for (char c : "()[]{}".toCharArray()) {
            assertTrue(BracketMatcher.isBracket(c));
        }
        assertFalse(BracketMatcher.isBracket('<'));
        assertFalse(BracketMatcher.isBracket('a'));
    }
}
