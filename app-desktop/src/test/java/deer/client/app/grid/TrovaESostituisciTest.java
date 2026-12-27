package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Il testo nuovo di «Trova e sostituisci» nella griglia, con le espressioni regolari e senza. */
class TrovaESostituisciTest {
    private static final GridFind REGEX = new GridFind("(Vi)(?<fine>go)", true, false, false);

    @Test
    void iGruppiConUnNumeroOUnNomeVannoNelTestoNuovo() {
        assertEquals("goVi 12", REGEX.replace("Vigo 12", "$2$1"));
        assertEquals("<go>", REGEX.replace("vigo", "<${fine}>"));
        // Il gruppo facoltativo che non corrisponde è vuoto, non un errore.
        assertEquals("[]", new GridFind("Vigo( nord)?", true, false, true).replace("Vigo", "[$1]"));
        // «$12» con un gruppo solo è il primo gruppo e un 2.
        assertEquals("Vigo2", new GridFind("(Vigo)", true, false, false).replace("Vigo", "$12"));
    }

    @Test
    void unTestoNuovoCheNonValeHaUnaSuaEccezione() {
        for (String replacement : List.of("$3", "${manca}", "${fine", "costa $", "fine\\")) {
            assertThrows(GridFind.InvalidReplacementException.class, () -> REGEX.replace("Vigo", replacement),
                    replacement);
        }
    }

    @Test
    void senzaEspressioneRegolareIlTestoNuovoValeAllaLettera() {
        assertEquals("$2\\", new GridFind("vigo", false, false, false).replace("Vigo", "$2\\"));
    }
}
