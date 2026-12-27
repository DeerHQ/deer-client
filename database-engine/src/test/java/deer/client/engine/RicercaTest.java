package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** I pattern della ricerca nel database. */
class RicercaTest {
    @Test
    void senzaJollySiCercaUnPezzoDelNome() {
        var p = MetadataSearch.regex("cli");
        assertTrue(p.matcher("CLIENTI").matches());
        assertTrue(p.matcher("vip_clienti").matches());
        assertFalse(p.matcher("ordini").matches());
        assertEquals(List.of("%cli%", "%CLI%"), MetadataSearch.jdbcPatterns("cli", "\\"));
    }

    @Test
    void asteriscoEPuntoInterrogativoSonoJolly() {
        var p = MetadataSearch.regex("ord?ni*");
        assertTrue(p.matcher("ORDINI_2024").matches());
        assertFalse(p.matcher("vecchi_ordini").matches());
        assertEquals(List.of("ord_ni%", "ORD_NI%"), MetadataSearch.jdbcPatterns("ord?ni*", "\\"));
    }

    @Test
    void percentualeESottolineatoDellUtenteSonoLettere() {
        var p = MetadataSearch.regex("a_b");
        assertTrue(p.matcher("xa_bx").matches());
        assertFalse(p.matcher("axb").matches());
        assertEquals(List.of("%a\\_b%", "%A\\_B%"), MetadataSearch.jdbcPatterns("a_b", "\\"));
        assertEquals(List.of("%a_b%", "%A_B%"), MetadataSearch.jdbcPatterns("a_b", ""));
        assertTrue(MetadataSearch.regex("a.b").matcher("a.b").matches());
        assertFalse(MetadataSearch.regex("a.b").matcher("axb").matches());
    }
}
