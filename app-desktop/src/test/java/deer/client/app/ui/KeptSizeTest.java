package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.ui.KeptSize.Size;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import javafx.geometry.Rectangle2D;
import org.junit.jupiter.api.Test;

/** Le misure sono quelle viste con il JavaFX di Windows e due schermi. */
class KeptSizeTest {
    private final KeptSize size = new KeptSize();
    private long now = 1;

    @Test
    void una_finestra_che_cambia_schermo_senza_cambiare_misura_resta_com_e() {
        assertKept(1, 900, 600);
        assertKept(1.5, 900, 600);
        assertKept(1.5, 899.3, 600.7);
        assertKept(1, 900, 600);
    }

    @Test
    void tornando_al_100_la_misura_cambiata_due_volte_torna_quella_di_prima() {
        assertKept(1.75, 900, 600);

        // Prima JavaFX con la scala nuova, poi Windows che divide ancora.
        assertKept(1, 900, 600);
        assertBack(900, 600, 1, 517, 351);
        assertKept(1, 900, 600);
    }

    @Test
    void anche_se_i_due_cambi_arrivano_insieme() {
        assertKept(1.5, 500, 350);

        assertBack(500, 350, 1, 335, 241);
    }

    @Test
    void anche_andando_verso_lo_schermo_con_la_scala_piu_grande() {
        assertKept(1, 900, 600);

        assertBack(900, 600, 1.5, 1347, 898);
    }

    @Test
    void una_misura_scelta_dall_utente_subito_dopo_vale() {
        assertKept(1, 900, 600);
        assertKept(1.5, 900, 600);

        for (int width = 890; width >= 500; width -= 10) {
            assertKept(1.5, width, 600);
        }
        assertKept(1.5, 640, 360);
    }

    @Test
    void anche_in_una_finestra_piccola_dove_le_due_misure_sono_vicine() {
        assertKept(1, 120, 90);
        assertKept(1.25, 120, 90);

        assertKept(1.25, 124, 93);
    }

    @Test
    void dopo_un_po_un_salto_e_dell_utente() {
        assertKept(1.5, 900, 600);
        assertKept(1, 900, 600);
        now += TimeUnit.MINUTES.toNanos(1);

        assertKept(1, 600, 400);
    }

    @Test
    void senza_un_cambio_di_scala_un_salto_e_dell_utente() {
        assertKept(1.5, 900, 600);

        assertKept(1.5, 600, 400);
        assertKept(1.5, 900, 600);
    }

    /** Due schermi con gli stessi pixel: la stessa metà, al 150%, misura esattamente come un salto. */
    @Test
    void una_finestra_che_windows_ha_disposto_non_si_guarda() {
        Rectangle2D area = new Rectangle2D(1920, 0, 1920, 1032);

        assertTrue(KeptSize.docked(new Rectangle2D(1913, 0, 974, 1039), area, 1), "metà");
        assertTrue(KeptSize.docked(new Rectangle2D(2869, 0, 982, 1043), area, 1.5), "metà al 150%");
        assertTrue(KeptSize.docked(new Rectangle2D(2873, 516, 974, 523), area, 1), "un quarto");
        assertTrue(KeptSize.docked(new Rectangle2D(2553, 0, 654, 1039), area, 1), "la colonna di mezzo");

        assertFalse(KeptSize.docked(new Rectangle2D(2100, 60, 900, 600), area, 1), "in mezzo allo schermo");
        assertFalse(KeptSize.docked(new Rectangle2D(1913, 60, 900, 600), area, 1), "contro un lato solo");
        assertFalse(KeptSize.docked(new Rectangle2D(2430, 60, 1350, 1092), area, 1.5), "oltre il fondo");
    }

    private void assertKept(double scale, double width, double height) {
        assertEquals(Optional.empty(), size.back(scale, width, height, now));
    }

    private void assertBack(double backWidth, double backHeight, double scale, double width, double height) {
        assertEquals(Optional.of(new Size(backWidth, backHeight)), size.back(scale, width, height, now));
    }
}
