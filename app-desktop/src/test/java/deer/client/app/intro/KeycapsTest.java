package deer.client.app.intro;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class KeycapsTest {
    @Test
    void ogniTastoHaIlSuoPosto() {
        assertEquals(List.of("⇧", "⌘", "P"), Keycaps.split("⇧⌘P"));
        assertEquals(List.of("⌃", "Spazio"), Keycaps.split("⌃Spazio"));
        assertEquals(List.of("Ctrl", "Maiusc", "Invio"), Keycaps.split("Ctrl+Maiusc+Invio"));
        assertEquals(List.of("Ctrl", "+"), Keycaps.split("Ctrl++"), "il tasto più");
        assertEquals(List.of("F5"), Keycaps.split("F5"));
        assertEquals(2, Keycaps.twiceShift().size());
        assertEquals(List.of(), Keycaps.of(null), "scorciatoia tolta");
    }
}
