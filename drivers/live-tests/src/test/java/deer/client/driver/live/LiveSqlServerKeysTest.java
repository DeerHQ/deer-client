package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.security.KeyInventory;
import deer.client.db.security.KeyKind;
import deer.client.db.security.KeyVault;
import deer.client.db.security.SecurityKey;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.time.LocalDate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le chiavi create compaiono nell'elenco, con l'avviso di scadenza e di copia mancante. */
@Tag(LiveEngine.TAG)
class LiveSqlServerKeysTest {
    private static final String PASSWORD = "Prova-" + java.util.UUID.randomUUID() + "-9a";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void certificatiEChiaviCreatiSiRileggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Le chiavi si provano su SQL Server");
        try (DatabaseSession s = engine.open()) {
            KeyVault vault = s.plugin().keyVault().orElseThrow();
            try {
                create(s, vault, KeyKind.CERTIFICATE, "dc_cert", LocalDate.now().plusDays(20).toString());
                create(s, vault, KeyKind.ASYMMETRIC, "dc_asim", "");
                create(s, vault, KeyKind.SYMMETRIC, "dc_simm", "");
                KeyInventory found = s.metadata().read((c, plugin) -> vault.read(c)).join();
                SecurityKey certificate = found.keys().stream().filter(k -> k.name().equals("dc_cert")).findFirst()
                        .orElseThrow();
                assertTrue(certificate.warnings(LocalDate.now()).contains(SecurityKey.Warning.EXPIRING));
                assertTrue(certificate.warnings(LocalDate.now()).contains(SecurityKey.Warning.NO_COPY));
                for (String name : new String[] {"dc_asim", "dc_simm"}) {
                    assertTrue(found.keys().stream().anyMatch(k -> k.name().equals(name)), name);
                }
            } finally {
                exec(s, "IF EXISTS (SELECT 1 FROM sys.symmetric_keys WHERE name = 'dc_simm') "
                        + "DROP SYMMETRIC KEY dc_simm");
                exec(s, "IF EXISTS (SELECT 1 FROM sys.asymmetric_keys WHERE name = 'dc_asim') "
                        + "DROP ASYMMETRIC KEY dc_asim");
                exec(s, "IF EXISTS (SELECT 1 FROM sys.certificates WHERE name = 'dc_cert') "
                        + "DROP CERTIFICATE dc_cert");
            }
        }
    }

    private static void create(DatabaseSession s, KeyVault vault, KeyKind kind, String name, String expiry) {
        for (AdminStatement st : vault.create(new KeyVault.NewKey(kind, "", name, PASSWORD, "prova", expiry, ""))) {
            exec(s, st.sql());
        }
    }
}
