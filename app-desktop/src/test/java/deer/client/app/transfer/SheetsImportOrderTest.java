package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SheetsImportOrderTest {

    @Test
    void prima_i_padri_e_un_giro_non_blocca() {
        Map<String, Set<String>> parents = new LinkedHashMap<>();
        parents.put("righe", Set.of("ordini"));
        parents.put("ordini", Set.of("clienti"));
        parents.put("clienti", Set.of());
        assertEquals(List.of("clienti", "ordini", "righe"), SheetsImport.parentsFirst(parents));
        Map<String, Set<String>> loop = new LinkedHashMap<>();
        loop.put("a", Set.of("b"));
        loop.put("b", Set.of("a"));
        assertEquals(List.of("b", "a"), SheetsImport.parentsFirst(loop));
    }
}
