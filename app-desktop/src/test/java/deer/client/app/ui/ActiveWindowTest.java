package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import org.junit.jupiter.api.Test;

class ActiveWindowTest {
    /** Uno schermo largo con la barra delle applicazioni in basso. */
    private static final Rectangle2D SCREEN = new Rectangle2D(0, 0, 3440, 1400);

    @Test
    void si_apre_centrata_sulla_finestra_da_cui_parte_non_sullo_schermo() {
        Rectangle2D app = new Rectangle2D(100, 200, 1200, 800);

        assertEquals(new Point2D(400, 450), ActiveWindow.centered(600, 300, app, SCREEN));
    }

    @Test
    void non_esce_dallo_schermo() {
        assertEquals(new Point2D(0, 0), ActiveWindow.centered(1000, 800, new Rectangle2D(20, 30, 300, 200), SCREEN));
        assertEquals(new Point2D(2440, 600),
                ActiveWindow.centered(1000, 800, new Rectangle2D(3100, 1200, 300, 200), SCREEN));
    }

    @Test
    void piu_grande_dello_schermo_tiene_in_vista_la_barra_del_titolo() {
        Rectangle2D second = new Rectangle2D(3440, 40, 1280, 680);

        assertEquals(new Point2D(3440, 40),
                ActiveWindow.centered(1400, 900, new Rectangle2D(3500, 100, 800, 500), second));
    }
}
