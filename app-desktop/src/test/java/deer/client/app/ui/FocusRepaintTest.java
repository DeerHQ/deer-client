package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javafx.beans.property.SimpleObjectProperty;
import javafx.scene.paint.Color;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Paint;
import org.junit.jupiter.api.Test;

class FocusRepaintTest {
    @Test
    void lo_sfondo_resta_dello_stesso_colore_ma_per_javafx_e_cambiato() {
        Color halfRed = Color.color(1, 0, 0, 0.5);
        SimpleObjectProperty<Paint> fill = new SimpleObjectProperty<>(halfRed);
        int[] invalidated = new int[1];
        fill.addListener(o -> invalidated[0]++);

        fill.set(FocusRepaint.same(fill.get()));

        assertEquals(halfRed, fill.get());
        assertNotSame(halfRed, fill.get());
        assertEquals(1, invalidated[0], "senza un cambio JavaFX ridisegna solo un pezzo della finestra");
    }

    @Test
    void uno_sfondo_che_non_e_un_colore_non_si_tocca() {
        Paint gradient = LinearGradient.valueOf("from 0% 0% to 100% 100%, red, blue");

        assertSame(gradient, FocusRepaint.same(gradient));
        assertNull(FocusRepaint.same(null));
    }

    @Test
    void vale_solo_su_windows() {
        assertTrue(FocusRepaint.appliesTo("Windows 11"));
        assertFalse(FocusRepaint.appliesTo("Linux"));
        assertFalse(FocusRepaint.appliesTo("Mac OS X"));
        assertFalse(FocusRepaint.appliesTo(""));
    }
}
