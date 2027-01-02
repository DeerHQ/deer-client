package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.security.ColumnProtection;
import java.lang.reflect.Proxy;
import javafx.scene.Group;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ProtectedReadTest {
    private final ConnectionProfile clear = ConnectionProfile.create("In chiaro", "sqlserver");
    private final ConnectionProfile hidden = ConnectionProfile.create("Cifrata", "sqlserver");

    private void readInClear() {
        ProtectedRead.forTest(clear.id(), (ColumnProtection) Proxy.newProxyInstance(
                ColumnProtection.class.getClassLoader(), new Class<?>[] {ColumnProtection.class},
                (proxy, method, args) -> null));
    }

    @AfterEach
    void spegni() {
        ProtectedRead.forTest(clear.id(), null);
    }

    @Test
    void senzaLetturaInChiaroNonSiRifiutaNiente() {
        assertTrue(ProtectedRead.refusal(clear, hidden, null).isEmpty());
        assertTrue(ProtectedRead.confirmLeaving(clear, null));
        assertDoesNotThrow(() -> ProtectedRead.requireHidden(clear));
    }

    @Test
    void bastaUnaConnessioneInChiaroPerRifiutare() {
        readInClear();
        assertTrue(ProtectedRead.refusal(hidden, null, clear).orElseThrow().contains("In chiaro"));
        assertThrows(IllegalStateException.class, () -> ProtectedRead.requireHidden(hidden, clear));
        assertTrue(ProtectedRead.refusal(hidden).isEmpty());
    }

    @Test
    void spentaLaLetturaLeRigheGiaLetteRestanoDaNonSalvare() {
        assertFalse(ProtectedRead.hasRead(clear));
        readInClear();
        ProtectedRead.forTest(clear.id(), null);
        assertTrue(ProtectedRead.hasRead(clear));
        assertFalse(ProtectedRead.hasRead(hidden));
        assertTrue(ProtectedRead.confirmKeeping(hidden, null));
    }

    @Test
    void unPannelloPrendeLaConnessioneDalContenitore() {
        Group grid = new Group();
        Group panel = new Group();
        grid.getChildren().add(new Group(panel));
        assertEquals(0, ProtectedRead.sourceOf(panel).length);
        ProtectedRead.source(grid, () -> new ConnectionProfile[] {clear});
        assertEquals(clear, ProtectedRead.sourceOf(panel)[0]);
    }
}
