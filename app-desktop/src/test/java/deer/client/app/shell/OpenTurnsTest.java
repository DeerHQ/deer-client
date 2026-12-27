package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OpenTurnsTest {
    private final OpenTurns<String> turns = new OpenTurns<>();

    @Test
    void ilFileChiestoSiMostraSeNonSiECambiataScheda() {
        var turn = turns.begin("aperta");

        assertTrue(turns.shows(turn, "aperta"));
    }

    @Test
    void unFileLentoNonToglieLaSchedaSceltaIntanto() {
        var turn = turns.begin("aperta");

        assertFalse(turns.shows(turn, "scelta dopo"));
        assertFalse(turns.shows(turn, null), "la scheda di prima si è chiusa");
    }

    @Test
    void diDueFileSiMostraLUltimoChiestoInQualunqueOrdineArrivino() {
        var slow = turns.begin("aperta");
        var quick = turns.begin("aperta");

        assertTrue(turns.shows(quick, "aperta"));
        assertFalse(turns.shows(slow, "aperta"));
    }

    @Test
    void unFileChiestoPrimaDiCambiareWorkspaceNonSiApreDopo() {
        var before = turns.begin("aperta");
        assertTrue(turns.wanted(before));

        turns.leave();

        assertFalse(turns.wanted(before));
        assertTrue(turns.wanted(turns.begin("dell'altro workspace")));
    }

    @Test
    void senzaSchedeSiMostraLUltimoAncheSeLaPrimaArrivataESceltaDaSe() {
        var first = turns.begin(null);
        var second = turns.begin(null);

        assertFalse(turns.shows(first, null));
        assertTrue(turns.shows(second, "prima arrivata"));
    }
}
