package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WindowsAssociationsTest {
    @Test
    void ilPercorsoEntraTraVirgoletteEIlPredefinitoNonSiTocca() {
        String added = WindowsAssociations.registry("C:\\Con spazi\\deer-client.exe", true);
        assertTrue(added.contains("@=\"\\\"C:\\\\Con spazi\\\\deer-client.exe\\\" \\\"%1\\\"\""), added);
        assertTrue(added.contains("\\.sql\\OpenWithProgids]"));
        assertFalse(added.contains("\\.sql]"), "il valore predefinito dell'estensione resta");
        assertTrue(WindowsAssociations.registry("x", false).contains("[-HKEY_CURRENT_USER"));
    }
}
