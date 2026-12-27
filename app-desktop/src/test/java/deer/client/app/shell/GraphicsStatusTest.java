package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Quando si avvisa che la grafica è passata al disegno software. */
class GraphicsStatusTest {
    @Test
    void suWindowsIlDisegnoSoftwareNonChiestoSiSegnala() {
        assertTrue(GraphicsStatus.shouldWarn("Windows 11", false, null));
        assertTrue(GraphicsStatus.shouldWarn("Windows 11", false, "d3d,sw"), "d3d chiesto ma non disponibile");
    }

    @Test
    void conLaSchedaGraficaOConLaSceltaEsplicitaNonSiAvvisa() {
        assertFalse(GraphicsStatus.shouldWarn("Windows 11", true, null));
        assertFalse(GraphicsStatus.shouldWarn("Windows 11", false, "sw"));
    }

    @Test
    void fuoriDaWindowsNonSiAvvisa() {
        assertFalse(GraphicsStatus.shouldWarn("Linux", false, null));
        assertFalse(GraphicsStatus.shouldWarn("Mac OS X", false, null));
    }
}
