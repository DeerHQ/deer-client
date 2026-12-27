package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FocusWatchTest {

    @Test
    void neverArrived() {
        FocusWatch watch = new FocusWatch();
        watch.seen("Button", false);
        assertFalse(watch.arrived());
        assertTrue(watch.problem().orElseThrow().contains("mai arrivato"));
    }

    @Test
    void arrivedLateAndStayed() {
        FocusWatch watch = new FocusWatch();
        watch.seen("Button", false);
        watch.seen("editor", true);
        assertTrue(watch.arrived());
        assertTrue(watch.problem().isEmpty());
    }

    @Test
    void arrivedThenMovedEvenIfItCameBack() {
        FocusWatch watch = new FocusWatch();
        watch.seen("editor", true);
        watch.seen("Button", false);
        assertTrue(watch.problem().orElseThrow().contains("passato a Button"));
        watch.seen("editor", true);
        assertTrue(watch.problem().orElseThrow().contains("tornato"));
    }
}
