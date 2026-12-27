package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class WhereConditionsTest {
    private static final String CELL = "\"nome\" = 'Cliente 1'";
    private static final String OTHER = "\"citta\" = 'Roma and co'";

    @Test
    void la_condizione_della_cella_si_aggiunge_con_and_a_quella_scritta() {
        assertEquals(CELL, WhereConditions.add("", CELL, false));
        assertEquals("id < 50 AND " + CELL, WhereConditions.add("id < 50", CELL, false));
        assertEquals("id between 1 and 9 AND " + CELL,
                WhereConditions.add("id between 1 and 9", CELL, false));
        assertEquals("id < 50 AND " + CELL, WhereConditions.add("id < 50 AND " + CELL, CELL, false));
    }

    @Test
    void con_un_or_il_testo_scritto_va_tra_parentesi_e_poi_le_perde() {
        String both = WhereConditions.add("id = 1 or id = 2", CELL, false);
        assertEquals("(id = 1 or id = 2) AND " + CELL, both);
        assertEquals("id = 1 or id = 2", WhereConditions.remove(both, List.of(CELL), false));
        // Un OR dentro una stringa o tra parentesi non conta.
        assertEquals("x = 'a or b' AND (y OR z) AND " + CELL,
                WhereConditions.add("x = 'a or b' AND (y OR z)", CELL, false));
    }

    @Test
    void un_commento_di_riga_non_si_mangia_la_condizione() {
        String both = WhereConditions.add("id < 50 -- primi", CELL, false);
        assertEquals("id < 50 AND " + CELL + " -- primi", both);
        assertEquals("id < 50 -- primi", WhereConditions.remove(both, List.of(CELL), false));
    }

    @Test
    void togliendo_i_filtri_resta_solo_cio_che_e_scritto_a_mano() {
        String where = "id < 50 AND " + CELL + " AND eta > 3 AND " + OTHER;
        assertEquals("id < 50 AND eta > 3", WhereConditions.remove(where, List.of(CELL, OTHER), false));
        assertEquals("", WhereConditions.remove(CELL + " AND " + OTHER, List.of(CELL, OTHER), false));
    }

    @Test
    void una_condizione_tolta_o_cambiata_a_mano_non_si_trova_piu() {
        assertTrue(WhereConditions.contains("id < 50 AND " + OTHER, OTHER, false));
        assertFalse(WhereConditions.contains("", CELL, false));
        assertFalse(WhereConditions.contains("id < 50", CELL, false));
        assertFalse(WhereConditions.contains(CELL + " OR id = 2", CELL, false));
        assertFalse(WhereConditions.contains("note = 'x AND " + CELL.replace("'", "''") + "'", CELL, false));
    }

    @Test
    void la_barra_rovesciata_fa_da_escape_solo_se_il_motore_lo_dice() {
        assertEquals("a = 'l\\' or b' AND " + CELL, WhereConditions.add("a = 'l\\' or b'", CELL, true));
        assertEquals("(a = '\\' or b = 1) AND " + CELL, WhereConditions.add("a = '\\' or b = 1", CELL, false));
    }
}
