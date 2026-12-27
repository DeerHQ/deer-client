package deer.client.platform.macos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * Scrive davvero nel portachiavi: gira solo con DEER_CLIENT_TEST_KEYCHAIN=1,
 * perché il primo accesso può aprire una finestra di conferma di macOS.
 */
@EnabledOnOs(OS.MAC)
@EnabledIfEnvironmentVariable(named = "DEER_CLIENT_TEST_KEYCHAIN", matches = "1")
class MacKeychainCredentialStoreTest {
    @Test
    void unaPasswordConCaratteriSpecialiSiRileggeESiCancella() throws Exception {
        var store = new MacKeychainCredentialStore();
        String key = "test:" + UUID.randomUUID();
        String password = "pà$$ \"wörd\" -w ; ok";
        store.store(key, Secret.of(password));
        try {
            assertEquals(password, store.read(key).orElseThrow().reveal());
        } finally {
            store.delete(key);
        }
        assertTrue(store.read(key).isEmpty());
    }
}
