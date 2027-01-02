package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleStructureFormsTest {
    private final OracleStructureForms forms = new OracleStructureForms(new OraclePlugin());

    @Test
    void lOpzioneAPagamentoVuoleLaSceltaEsplicita() {
        var form = forms.storage(new MetaNode(MetaKind.TABLE, "T", null, "S", null, null, "", false));
        var values = new java.util.HashMap<>(Map.of("tablespace", "", "compression", "ROW STORE COMPRESS ADVANCED",
                "paid", "false"));
        assertTrue(form.statements().apply(values).isEmpty());
        values.put("paid", "true");
        assertEquals(2, form.statements().apply(values).size());
    }
}
