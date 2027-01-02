package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlServerColumnProtectionTest {
    @Test
    void ilFileDiChiaviSiCreaESiRiapre(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("chiavi.p12");
        char[] password = "Prova-di-password".toCharArray();
        ColumnKeyStore.ensure(file, password, "prima");
        ColumnKeyStore.ensure(file, password, "seconda");
        ColumnKeyStore.ensure(file, password, "prima");
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(file)) {
            store.load(in, password);
        }
        assertEquals(2, store.size());
        assertTrue(store.isKeyEntry("prima"));
        X509Certificate certificate = (X509Certificate) store.getCertificate("prima");
        certificate.checkValidity();
        certificate.verify(certificate.getPublicKey());
    }

    @Test
    void tipiDichiaratiECollationBinaria() {
        assertEquals("nvarchar(20)", SqlServerColumnProtection.declared("nvarchar", 40, 0, 0));
        assertEquals("decimal(10,2)", SqlServerColumnProtection.declared("decimal", 9, 10, 2));
        assertEquals("Latin1_General_100_BIN2", SqlServerColumnProtection.binary("Latin1_General_100_CI_AS_SC_UTF8"));
        assertEquals("Latin1_General_BIN2", SqlServerColumnProtection.binary("SQL_Latin1_General_CP1_CI_AS"));
        assertEquals("Cyrillic_General_BIN2", SqlServerColumnProtection.binary("Cyrillic_General_BIN"));
    }
}
