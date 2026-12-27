package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.automation.Notifications;
import org.junit.jupiter.api.Test;

class AvvisoQueryLungaTest {
    @Test
    void lAvvisoDellaQueryLungaFinisceNelCentroNotificheConLaSuaGravita() {
        assertEquals(Notifications.Level.OK, ExecutionExtras.longQueryLevel(false, 0));
        assertEquals(Notifications.Level.ERROR, ExecutionExtras.longQueryLevel(false, 2));
        assertEquals(Notifications.Level.WARNING, ExecutionExtras.longQueryLevel(true, 0));
        int before = Notifications.all().size();
        Notifications.add(ExecutionExtras.longQueryLevel(false, 1), "fine", "testo");
        assertEquals(Math.min(Notifications.MAX, before + 1), Notifications.all().size());
        assertEquals(Notifications.Level.ERROR, Notifications.all().getFirst().level());
    }
}
