package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

class IdentifierAtTest {
    @Test
    void ilNomeConLoSchema() {
        String sql = "select * from vendite.\"Ordini\" o";
        var name = IdentifierAt.at(sql, sql.indexOf("Ordini") + 2, SqlFlavor.POSTGRESQL).orElseThrow();
        assertEquals("vendite", name.schema());
        assertEquals("Ordini", name.name());
        assertEquals(sql.indexOf('"'), name.start());
    }

    @Test
    void ilNomeSenzaSchema() {
        String sql = "select * from clienti";
        var name = IdentifierAt.at(sql, sql.length() - 1, SqlFlavor.POSTGRESQL).orElseThrow();
        assertNull(name.schema());
        assertEquals("clienti", name.name());
    }

    @Test
    void paroleChiaveEStringheNonSonoNomi() {
        String sql = "select 'clienti' from t";
        assertTrue(IdentifierAt.at(sql, 2, SqlFlavor.POSTGRESQL).isEmpty());
        assertTrue(IdentifierAt.at(sql, 10, SqlFlavor.POSTGRESQL).isEmpty());
    }
}
