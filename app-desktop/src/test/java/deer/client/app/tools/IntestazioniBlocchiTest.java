package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import deer.client.app.I18n;
import deer.client.app.shell.Workspaces;
import org.junit.jupiter.api.Test;

class IntestazioniBlocchiTest {
    @Test
    void leColonneNoteDelMonitorDeiBlocchiSiTraducono() {
        assertEquals(I18n.t("tools.locks.column.modalita"), LockMonitorDialog.header("MODALITA"));
        assertNotEquals("bloccata_da", LockMonitorDialog.header("bloccata_da"));
        assertEquals("altra_colonna", LockMonitorDialog.header("altra_colonna"));
    }

    @Test
    void unWorkspaceNonSiChiamaComeQuelloPredefinito() {
        assertEquals(true, Workspaces.sameName("predefinito ", "Predefinito"));
        assertEquals(false, Workspaces.sameName("Predefinito 2", "Predefinito"));
    }
}
