package deer.client.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Gira solo su Windows, dove scrive e cancella una credenziale di prova. */
@EnabledOnOs(OS.WINDOWS)
class WindowsCredentialStoreTest {
    @Test
    void unaPasswordConCaratteriSpecialiSiRileggeESiCancella() throws Exception {
        var store = new WindowsCredentialStore();
        assertTrue(store.isAvailable());
        String key = "test:" + UUID.randomUUID();
        String password = "pà$$ \"wörd\" ; ok";
        store.store(key, Secret.of(password));
        try {
            assertEquals(password, store.read(key).orElseThrow().reveal());
        } finally {
            store.delete(key);
        }
        assertTrue(store.read(key).isEmpty());
    }
}
