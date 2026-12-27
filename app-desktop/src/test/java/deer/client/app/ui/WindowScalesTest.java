package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.platform.WindowPlace.Place;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class WindowScalesTest {
    /** La scala che JavaFX ricorda per lo schermo 1. */
    private double remembered = 1;
    private int reads;

    /** Con un JavaFX nuovo che non ha più quei metodi la correzione si spegnerebbe da sola, in silenzio. */
    @Test
    void questo_javafx_ha_i_metodi_interni_che_servono() {
        assertDoesNotThrow(WindowScales.Internals::load);
    }

    @Test
    void ogni_volta_che_la_scala_dello_schermo_cambia_javafx_la_rilegge() {
        for (double scale : new double[] {1, 1.5, 1, 1.5, 1.75, 1.5}) {
            assertEquals(Optional.of(scale), find(scale, scale));
            assertEquals(Optional.of(scale), find(scale, scale));
        }
        assertEquals(5, reads);
    }

    @Test
    void con_una_scala_imposta_si_rilegge_una_volta_sola() {
        for (int i = 0; i < 3; i++) {
            assertEquals(Optional.empty(), find(1.25, 1));
        }
        assertEquals(1, reads);
    }

    /** Cerca lo schermo con la scala del sistema; rileggendolo, JavaFX ne ricorda un'altra. */
    private Optional<Double> find(double system, double afterReading) {
        return WindowScales.reread(new Place(1, system),
                place -> place.scale() == remembered ? Optional.of(remembered) : Optional.empty(), () -> {
                    reads++;
                    remembered = afterReading;
                });
    }
}
