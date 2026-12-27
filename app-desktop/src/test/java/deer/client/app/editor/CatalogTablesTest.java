package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sqltools.TableRef;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le strutture del catalogo del completamento quando i nomi arrivano prima. */
class CatalogTablesTest {
    private static TableRef table(String name) {
        return new TableRef("public", name, TableRef.Kind.TABLE);
    }

    @Test
    void iNomiNuoviPrendonoIlPostoDeiSoliNomiVecchi() {
        SchemaTables tables = new SchemaTables();
        assertTrue(tables.publishNames("public", List.of(table("a"))));
        // Un DDL tra i nomi e le colonne: la rilettura dà i nomi con la tabella nuova.
        assertTrue(tables.publishNames("public", List.of(table("a"), table("nuova"))));
        assertEquals(2, tables.get("public").size());
        assertTrue(tables.namesOnly("public"));
    }

    @Test
    void iNomiNonPrendonoIlPostoDeiDatiInteri() {
        SchemaTables tables = new SchemaTables();
        tables.publish("public", List.of(table("a")));
        assertFalse(tables.publishNames("public", List.of()));
        assertEquals(1, tables.get("public").size());
        assertFalse(tables.namesOnly("public"));
    }

    @Test
    void unNomeCheMancaNonFaScorrereLeAltreVoci() {
        NameIndex<String> keys = new NameIndex<>();
        for (int i = 0; i < 5001; i++) {
            keys.put("a\0Tabella" + i, "chiavi" + i);
        }
        assertEquals("chiavi7", keys.get("A\0tabella7").orElseThrow());
        // Uno schema intero e uno di cui ci sono solo i nomi: un milione di mancanze.
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (int pass = 0; pass < 200; pass++) {
                for (int i = 0; i < 5001; i++) {
                    assertTrue(keys.get("b\0tabella" + i).isEmpty());
                }
            }
        });
    }
}
