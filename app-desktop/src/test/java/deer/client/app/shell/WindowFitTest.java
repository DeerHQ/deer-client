package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** La finestra iniziale sta nello schermo anche con una scala alta. */
class WindowFitTest {
    @Test
    void unaFinestraCheCresceRestaNelloSchermo() {
        assertEquals(20, WindowFit.top(20, 700, 0, 768), "ci sta: non si muove");
        assertEquals(8, WindowFit.top(47, 760, 0, 768), "si sposta in su quanto basta");
        assertEquals(30, WindowFit.top(47, 738, 30, 768), "mai sopra la barra del sistema");
    }

    @Test
    void laFinestraPredefinitaNonStaSuUnFullHdAl150PerCento() {
        assertTrue(WindowFit.exceeds(800, 1080 / 1.5));
        assertFalse(WindowFit.exceeds(1280, 3440 / 2.0));
    }

    @Test
    void contaAncheLaBarraDelTitolo() {
        assertTrue(WindowFit.exceeds(800, 820), "il contenuto ci sta, la barra del titolo no");
        assertFalse(WindowFit.exceeds(800, 800 + WindowFit.DECORATION));
    }
}
