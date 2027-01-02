package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.security.KeyKind;
import deer.client.db.security.KeyVault;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerKeysTest {
    private final KeyVault vault = new SqlServerPlugin().keyVault().orElseThrow();

    @Test
    void laPasswordNonCompareNelTestoMostrato() {
        List<AdminStatement> sql = vault.create(new KeyVault.NewKey(KeyKind.CERTIFICATE, "master", "prova",
                "Se'greta-1", "soggetto", "2030-01-31", ""));
        AdminStatement create = sql.getLast();
        assertFalse(create.shown().contains("greta"), create.shown());
        assertFalse(create.scrub("errore vicino a N'Se''greta-1'").contains("greta"));
        assertTrue(create.sql().contains("N'Se''greta-1'") && create.sql().contains("'20300131'"));
        assertThrows(IllegalArgumentException.class, () -> vault.create(
                new KeyVault.NewKey(KeyKind.MASTER_KEY, "", "", "", "", "", "")));
    }
}
