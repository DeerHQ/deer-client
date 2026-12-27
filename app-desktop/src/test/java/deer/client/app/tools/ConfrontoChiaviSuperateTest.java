package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Quando l'esito del confronto dei dati, e con esso il suo script, è superato. */
class ConfrontoChiaviSuperateTest {
    @Test
    void conUnAltraChiaveLEsitoESuperato() {
        for (String text : List.of("codice", "id, codice", "")) {
            assertEquals("datacompare.outdatedKeys",
                    DataCompareDialog.outdatedMessage(true, List.of("id"), text), text);
        }
    }

    @Test
    void conLaStessaChiaveValeAncora() {
        assertNull(DataCompareDialog.outdatedMessage(true, List.of("id", "codice"), " id ,codice, "));
    }

    @Test
    void conAltrePartiRestaLAvvisoSulleParti() {
        assertEquals("datacompare.outdated", DataCompareDialog.outdatedMessage(false, List.of("id"), "codice"));
    }
}
