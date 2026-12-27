package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.features.TableDesigner.ColumnRow;
import org.junit.jupiter.api.Test;

/** Ciò che il progettista sa di una colonna e non mostra resta anche quando se ne cambia un'altra cosa. */
class ColonnaRiscrittaTest {
    private static final String UPDATE = "ON UPDATE CURRENT_TIMESTAMP(3)";

    private static ColumnRow row(String defaultValue, String generation, boolean generated) {
        return new ColumnRow(new ColumnSpec("quando", "quando", "datetime(3)", 0, 0, true, defaultValue, false, false,
                "", generation, generated));
    }

    @Test
    void lAggiornamentoAutomaticoResta() {
        ColumnRow row = row("CURRENT_TIMESTAMP(3)", UPDATE, false);
        row.notNull.set(false);
        row.defaultValue.set("");
        assertEquals(UPDATE, row.toSpec().generation());
    }

    @Test
    void senzaFormulaUnaColonnaCalcolataNonTieneLaSuaGenerazione() {
        ColumnRow row = row("a + 1", "GENERATED ALWAYS AS (a + 1) STORED", true);
        row.defaultValue.set("");
        assertEquals("", row.toSpec().generation());
    }
}
