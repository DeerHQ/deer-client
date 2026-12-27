package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.I18n;
import java.util.List;
import org.junit.jupiter.api.Test;

/** «Copia le istruzioni» della finestra «Transazione e isolamento…». */
class TransactionDialogTest {
    @Test
    void laCopiaDiceSeMancanoLeUltimeModifiche() {
        assertEquals("", TransactionDialog.copyText(List.of(), 0));
        assertEquals("a;\nb;\n", TransactionDialog.copyText(List.of("a", "b"), 0));
        assertEquals("-- " + I18n.t("tools.tx.partial", 3) + "\na;\n", TransactionDialog.copyText(List.of("a"), 3));
    }
}
