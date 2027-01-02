package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AnalyticsWindowTest {

    @Test
    void lEditorAccettaSoloLetture() {
        assertTrue(AnalyticsWindow.readsOnly("-- nota\nEVALUATE Vendite"));
        assertFalse(AnalyticsWindow.readsOnly("/* SELECT */ {\"refresh\": {}}"));
        assertTrue(AnalyticsWindow.tmsl("process", "d", "T/P").contains("\"partition\": \"P\""));
    }
}
