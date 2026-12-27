package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ParametersDialogTest {
    @Test
    void ilModuloAccettaComeNumeroSoloQuelloCheSiPuoSostituire() {
        assertTrue(ParametersDialog.isNumber(" -12.5e3 "));
        assertTrue(ParametersDialog.isNumber(".5"));
        assertFalse(ParametersDialog.isNumber("dodici"));
        // Cifre arabo-indiche: BigDecimal le legge, l'SQL no.
        assertFalse(ParametersDialog.isNumber("\u0661\u0662"));
    }
}
