package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MenuKeyTest {

    @Test
    void suLinuxEMacOsITastiDelMenuLiLeggeLApp() {
        assertTrue(A11y.menuFromKeys("Linux"));
        assertTrue(A11y.menuFromKeys("Mac OS X"));
        assertFalse(A11y.menuFromKeys("Windows 11"));
    }
}
