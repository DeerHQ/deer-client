package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.AdminStatement;
import deer.client.db.security.ColumnProtection;
import deer.client.db.security.KeyVault;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Chiavi di colonna, cifratura di colonne esistenti, lettura e ricerca in chiaro, copia del certificato. */
@Tag(LiveEngine.TAG)
class LiveSqlServerColumnProtectionTest {
    private static final char[] PASSWORD = ("Prova-" + UUID.randomUUID() + "-9a").toCharArray();

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String first(DatabaseSession s, String sql) {
        return s.<String>readAside(c -> {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                if (!rs.next()) {
                    return "";
                }
                Object value = rs.getObject(1);
                return value instanceof byte[] b ? "byte:" + b.length : String.valueOf(value);
            }
        }).join();
    }

    @Test
    void colonneCifrateSiRileggonoESiCercano(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Always Encrypted si prova su SQL Server");
        String store = dir.resolve("chiavi.p12").toString();
        try (DatabaseSession admin = engine.open()) {
            ColumnProtection protection = admin.plugin().keyVault().orElseThrow().columnProtection().orElseThrow();
            try (DatabaseSession clear = engine.open(engine.profile(true,
                    protection.connectionProperties(store, PASSWORD)))) {
                exec(admin, "CREATE TABLE dc_protetta (id int NOT NULL PRIMARY KEY, codice varchar(20) NOT NULL, "
                        + "saldo decimal(10,2) NULL)");
                exec(admin, "INSERT INTO dc_protetta VALUES (1, 'uno', 10.50), (2, 'due', NULL)");
                List<AdminStatement> keys = clear.<List<AdminStatement>>readAside(c -> protection.createKeys(c,
                        store, PASSWORD, "dc_alias", "dc_cmk", "dc_cek")).join();
                keys.forEach(k -> exec(admin, k.sql()));
                for (String column : new String[] {"codice", "saldo"}) {
                    var chosen = new ColumnProtection.Column("dbo", "dc_protetta", column, "dc_cek", true);
                    clear.readAside(c -> protection.encrypt(c, chosen, rows -> {}, () -> false)).join();
                }
                assertEquals("uno", first(clear, "SELECT codice FROM dc_protetta WHERE id = 1"));
                assertEquals("10.50", first(clear, "SELECT saldo FROM dc_protetta WHERE id = 1"));
                assertEquals("2", first(admin, "SELECT COUNT(*) FROM dc_protetta"));
                assertNotEquals("uno", first(admin, "SELECT codice FROM dc_protetta WHERE id = 1"));
                String found = clear.<String>readAside(c -> {
                    String sql = "SELECT id FROM dc_protetta WHERE codice = ? AND id < ?";
                    try (PreparedStatement ps = c.prepareStatement(sql)) {
                        protection.bind(ps, sql, List.of("due", "9"));
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next() ? rs.getString(1) : "";
                        }
                    }
                }).join();
                assertEquals("2", found);
            } finally {
                exec(admin, "IF OBJECT_ID('dc_protetta') IS NOT NULL DROP TABLE dc_protetta");
                exec(admin, "IF EXISTS (SELECT 1 FROM sys.column_encryption_keys WHERE name = 'dc_cek') "
                        + "DROP COLUMN ENCRYPTION KEY dc_cek");
                exec(admin, "IF EXISTS (SELECT 1 FROM sys.column_master_keys WHERE name = 'dc_cmk') "
                        + "DROP COLUMN MASTER KEY dc_cmk");
            }
        }
    }

    @Test
    void laCopiaDelCertificatoSiRiapre() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "La copia del certificato si prova su SQL Server");
        String file = "/var/opt/mssql/data/dc_" + UUID.randomUUID();
        try (DatabaseSession s = engine.open()) {
            KeyVault vault = s.plugin().keyVault().orElseThrow();
            ColumnProtection protection = vault.columnProtection().orElseThrow();
            boolean ownMaster = first(s, "SELECT COUNT(*) FROM master.sys.symmetric_keys "
                    + "WHERE name = '##MS_DatabaseMasterKey##'").equals("0");
            try {
                if (ownMaster) {
                    exec(s, "EXEC master.sys.sp_executesql N'CREATE MASTER KEY ENCRYPTION BY PASSWORD = ''"
                            + new String(PASSWORD) + "'''");
                }
                exec(s, "EXEC master.sys.sp_executesql N'CREATE CERTIFICATE dc_tde WITH SUBJECT = ''prova'''");
                exec(s, "EXEC master.sys.sp_executesql N'BACKUP CERTIFICATE dc_tde TO FILE = ''" + file
                        + ".cer'' WITH PRIVATE KEY (FILE = ''" + file + ".pvk'', ENCRYPTION BY PASSWORD = ''"
                        + new String(PASSWORD) + "'')'");
                String print = s.<String>readAside(c -> protection.thumbprint(c, "dc_tde")).join();
                exec(s, "EXEC master.sys.sp_executesql N'DROP CERTIFICATE dc_tde'");
                assertTrue(s.<Boolean>readAside(c -> protection.verifyCopy(c, file + ".cer", file + ".pvk",
                        PASSWORD, print)).join());
            } finally {
                exec(s, "EXEC master.sys.sp_executesql N'IF EXISTS (SELECT 1 FROM sys.certificates "
                        + "WHERE name = ''dc_tde'') DROP CERTIFICATE dc_tde'");
                if (ownMaster) {
                    exec(s, "EXEC master.sys.sp_executesql N'DROP MASTER KEY'");
                }
            }
        }
    }
}
