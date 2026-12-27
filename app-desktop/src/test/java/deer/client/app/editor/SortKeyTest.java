package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class SortKeyTest {
    @Test
    void lOrdineDelleIntestazioniDiventaUnOrderByQuotato() {
        List<SortKey> keys = List.of(new SortKey("nome", true), new SortKey("data \"x\"", false));
        assertEquals("\"nome\", \"data \"\"x\"\"\" DESC",
                SortKey.orderBy(keys, s -> "\"" + s.replace("\"", "\"\"") + "\""));
    }

    @Test
    void senzaColonneNonCeOrdine() {
        assertEquals("", SortKey.orderBy(List.of(), s -> s));
    }
}
