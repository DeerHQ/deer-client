package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OracleWalletTest {
    @Test
    void unPkcs12SiApreSoloConLaSuaPassword(@TempDir Path dir) throws Exception {
        char[] password = "Prova-wallet-1".toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry("voce", new SecretKeySpec(new byte[32], "AES"), password, null);
        Path file = dir.resolve("ewallet.p12");
        try (var out = Files.newOutputStream(file)) {
            store.store(out, password);
        }
        assertTrue(OracleAddresses.opens(file, password));
        assertFalse(OracleAddresses.opens(file, "altra".toCharArray()));
    }
}
