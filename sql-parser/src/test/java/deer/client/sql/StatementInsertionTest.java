package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class StatementInsertionTest {
    private static String insert(String script, int caret) {
        StatementInsertion p = StatementInsertion.plan(script, caret, "-- proposta\nselect 2", SqlFlavor.STANDARD);
        StringBuilder sb = new StringBuilder(script).insert(p.at(), p.block());
        if (p.terminatorAt() >= 0) {
            sb.insert(p.terminatorAt(), p.terminator());
        }
        return sb.toString();
    }

    @Test
    void allIstruzionePrimaSiAggiungeIlPuntoEVirgolaCheManca() {
        String script = "select * from clienti";
        assertEquals("select * from clienti;\n\n-- proposta\nselect 2\n", insert(script, script.length()));
    }

    /** Le istruzioni della cronologia sono senza punto e virgola: riprese due volte restano due. */
    @Test
    void dueRipreseDallaCronologiaRestanoDueIstruzioni() {
        String query = StatementInsertion.terminated("select 81 -- nota", SqlFlavor.STANDARD);
        assertEquals("select 81; -- nota", query);
        String once = StatementInsertion.plan("", 0, query, SqlFlavor.STANDARD).block();
        StatementInsertion again = StatementInsertion.plan(once, once.length(), query, SqlFlavor.STANDARD);
        assertEquals(-1, again.terminatorAt());
        assertEquals("select 81; -- nota\n\nselect 81; -- nota\n", once + again.block());
        assertEquals(query, StatementInsertion.terminated(query, SqlFlavor.STANDARD));
    }

    @Test
    void ilPuntoEVirgolaVaPrimaDelCommentoFinale() {
        String script = "select 1 -- nota\n/* altra */";
        assertEquals("select 1; -- nota\n/* altra */\n\n-- proposta\nselect 2\n", insert(script, script.length()));
    }

    @Test
    void seIlPuntoEVirgolaCeNonSeNeAggiungeUnAltro() {
        assertEquals("select 1;\n\n-- proposta\nselect 2\n", insert("select 1;", 9));
        assertEquals("select 1;\n\n-- proposta\nselect 2\n", insert("select 1;", 8));
    }

    @Test
    void ilCursoreDentroUnIstruzioneNonLaSpezzaEChiSegueRestaASe() {
        assertEquals("select *\nfrom a;\n\n-- proposta\nselect 2\n", insert("select *\nfrom a", 3));
        assertEquals("-- proposta\nselect 2;\nselect 1", insert("select 1", 0));
    }
}
