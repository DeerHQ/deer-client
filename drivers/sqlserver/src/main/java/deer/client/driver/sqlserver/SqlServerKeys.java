package deer.client.driver.sqlserver;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.security.DatabaseEncryption;
import deer.client.db.security.KeyInventory;
import deer.client.db.security.KeyKind;
import deer.client.db.security.KeyVault;
import deer.client.db.security.SecurityKey;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cifratura trasparente, chiavi e certificati di SQL Server. Si leggono il
 * database della connessione e {@code master}, dove stanno i certificati
 * della cifratura dei database e dei backup.
 */
final class SqlServerKeys implements KeyVault {
    /** EngineEdition di Azure SQL Database: niente nomi a tre parti né cronologia dei backup. */
    private static final int AZURE = 5;

    private final SqlServerPlugin plugin;

    SqlServerKeys(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public java.util.Optional<deer.client.db.security.ColumnProtection> columnProtection() {
        return java.util.Optional.of(new SqlServerColumnProtection(plugin));
    }

    @FunctionalInterface
    private interface Row {
        void read(ResultSet rs) throws SQLException;
    }

    private static void query(Connection c, String sql, Row row) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                row.read(rs);
            }
        }
    }

    @Override
    public KeyInventory read(Connection c) throws SQLException {
        String[] current = {""};
        int[] edition = {0};
        query(c, "SELECT DB_NAME(), CAST(SERVERPROPERTY('EngineEdition') AS int)", rs -> {
            current[0] = rs.getString(1);
            edition[0] = rs.getInt(2);
        });
        boolean azure = edition[0] == AZURE;
        List<Explanation> problems = new ArrayList<>();
        // Impronta del certificato (o chiave asimmetrica) che protegge, e chi la usa.
        Map<String, List<SecurityKey.Use>> uses = new HashMap<>();

        Map<String, Object[]> encrypted = new HashMap<>();
        try {
            query(c, "SELECT DB_NAME(database_id), encryption_state, percent_complete, key_algorithm, key_length, "
                    + "encryptor_thumbprint FROM sys.dm_database_encryption_keys", rs -> {
                String database = rs.getString(1);
                String thumbprint = hex(rs.getBytes(6));
                encrypted.put(database, new Object[] {rs.getInt(2), rs.getDouble(3),
                        rs.getString(4) + " " + rs.getInt(5), thumbprint});
                if (!"tempdb".equalsIgnoreCase(database)) {
                    use(uses, thumbprint, SecurityKey.UseKind.DATABASE, database);
                }
            });
        } catch (SQLException e) {
            problems.add(SqlServerText.KEYS_STATE_UNKNOWN.text());
        }
        if (!azure) {
            try {
                query(c, "SELECT DISTINCT database_name, encryptor_thumbprint FROM msdb.dbo.backupset "
                        + "WHERE encryptor_thumbprint IS NOT NULL",
                        rs -> use(uses, hex(rs.getBytes(2)), SecurityKey.UseKind.BACKUP, rs.getString(1)));
            } catch (SQLException e) {
                problems.add(SqlServerText.KEYS_BACKUPS_UNKNOWN.text());
            }
        }

        List<SecurityKey> keys = new ArrayList<>();
        Map<String, String> names = new HashMap<>();
        keys(c, current[0], "sys.", azure, uses, names, keys);
        if (!azure && !"master".equalsIgnoreCase(current[0])) {
            try {
                keys(c, "master", "master.sys.", false, uses, names, keys);
            } catch (SQLException e) {
                problems.add(SqlServerText.KEYS_MASTER_UNKNOWN.text());
            }
        }

        List<DatabaseEncryption> databases = new ArrayList<>();
        query(c, "SELECT name, is_encrypted FROM sys.databases ORDER BY name", rs -> {
            String name = rs.getString(1);
            Object[] key = encrypted.get(name);
            boolean on = rs.getBoolean(2);
            if (key == null) {
                databases.add(new DatabaseEncryption(name,
                        on ? DatabaseEncryption.State.ON : DatabaseEncryption.State.OFF, 0, "", ""));
            } else {
                databases.add(new DatabaseEncryption(name, state((Integer) key[0]), (Double) key[1],
                        (String) key[2], names.getOrDefault((String) key[3], "")));
            }
        });
        return new KeyInventory(current[0], databases, keys, problems);
    }

    static DatabaseEncryption.State state(int code) {
        return switch (code) {
            case 0, 1 -> DatabaseEncryption.State.OFF;
            case 2 -> DatabaseEncryption.State.ENCRYPTING;
            case 3 -> DatabaseEncryption.State.ON;
            case 4, 6 -> DatabaseEncryption.State.CHANGING;
            case 5 -> DatabaseEncryption.State.DECRYPTING;
            default -> DatabaseEncryption.State.UNKNOWN;
        };
    }

    private static void use(Map<String, List<SecurityKey.Use>> uses, String thumbprint, SecurityKey.UseKind kind,
            String name) {
        uses.computeIfAbsent(thumbprint, k -> new ArrayList<>()).add(new SecurityKey.Use(kind, name));
    }

    private static String hex(byte[] bytes) {
        return bytes == null ? "" : HexFormat.of().formatHex(bytes);
    }

    private static void keys(Connection c, String database, String sys, boolean azure,
            Map<String, List<SecurityKey.Use>> uses, Map<String, String> names, List<SecurityKey> out)
            throws SQLException {
        query(c, "SELECT k.thumbprint, s.name FROM " + sys + "key_encryptions k JOIN " + sys
                + "symmetric_keys s ON s.symmetric_key_id = k.key_id WHERE k.thumbprint IS NOT NULL",
                rs -> use(uses, hex(rs.getBytes(1)), SecurityKey.UseKind.KEY, rs.getString(2)));
        query(c, "SELECT name, expiry_date, pvt_key_encryption_type, pvt_key_last_backup_date, thumbprint, "
                + "key_length FROM " + sys + "certificates WHERE name NOT LIKE '##%' ORDER BY name", rs -> {
            String name = rs.getString(1);
            String thumbprint = hex(rs.getBytes(5));
            names.put(thumbprint, name);
            Timestamp expiry = rs.getTimestamp(2);
            Timestamp last = rs.getTimestamp(4);
            SecurityKey.Copy copy = "NA".equals(rs.getString(3)) ? SecurityKey.Copy.NOT_APPLICABLE
                    : last != null ? SecurityKey.Copy.RECORDED
                    : azure ? SecurityKey.Copy.UNKNOWN : SecurityKey.Copy.MISSING;
            int bits = rs.getInt(6);
            out.add(new SecurityKey(KeyKind.CERTIFICATE, database, name, bits > 0 ? "RSA " + bits : "",
                    expiry == null ? null : expiry.toLocalDateTime().toLocalDate(),
                    uses.getOrDefault(thumbprint, List.of()), copy, time(last)));
        });
        query(c, "SELECT name, algorithm_desc, thumbprint FROM " + sys
                + "asymmetric_keys WHERE name NOT LIKE '##%' ORDER BY name", rs -> {
            String name = rs.getString(1);
            String thumbprint = hex(rs.getBytes(3));
            names.put(thumbprint, name);
            out.add(new SecurityKey(KeyKind.ASYMMETRIC, database, name, rs.getString(2), null,
                    uses.getOrDefault(thumbprint, List.of()), SecurityKey.Copy.NOT_APPLICABLE, null));
        });
        query(c, "SELECT name, algorithm_desc FROM " + sys + "symmetric_keys WHERE name NOT LIKE '##%' "
                + "OR name = '##MS_DatabaseMasterKey##' ORDER BY name", rs -> {
            String name = rs.getString(1);
            boolean master = "##MS_DatabaseMasterKey##".equals(name);
            // Della chiave principale il server non registra le copie.
            out.add(new SecurityKey(master ? KeyKind.MASTER_KEY : KeyKind.SYMMETRIC, database, name,
                    rs.getString(2), null, List.of(),
                    master ? SecurityKey.Copy.UNKNOWN : SecurityKey.Copy.NOT_APPLICABLE, null));
        });
    }

    private static LocalDateTime time(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    // ------------------------------------------------------------------ creazione e copia

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    private static ExplainedArgumentException missing(SqlServerText what) {
        return new ExplainedArgumentException(what.text());
    }

    private static String literal(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    /** L'istruzione, con la password coperta nel testo mostrato. */
    private static AdminStatement secret(String before, String password, String after) {
        String hidden = literal(password);
        return new AdminStatement(before + hidden + after, before + "N'" + AdminStatement.MASK + "'" + after,
                List.of(hidden, password, password.replace("'", "''")));
    }

    private List<AdminStatement> in(String database, AdminStatement statement) {
        return blank(database) ? List.of(statement)
                : List.of(AdminStatement.of("USE " + plugin.quoteIdentifier(database.strip()) + ";"), statement);
    }

    @Override
    public List<AdminStatement> create(NewKey key) {
        if (key.kind() != KeyKind.MASTER_KEY && blank(key.name())) {
            throw missing(SqlServerText.KEYS_NEED_NAME);
        }
        String name = key.kind() == KeyKind.MASTER_KEY ? "" : plugin.quoteIdentifier(key.name().strip());
        boolean password = !blank(key.password());
        AdminStatement statement = switch (key.kind()) {
            case MASTER_KEY -> {
                if (!password) {
                    throw missing(SqlServerText.KEYS_NEED_PASSWORD);
                }
                yield secret("CREATE MASTER KEY ENCRYPTION BY PASSWORD = ", key.password(), ";");
            }
            case CERTIFICATE -> {
                if (blank(key.subject())) {
                    throw missing(SqlServerText.KEYS_NEED_SUBJECT);
                }
                String tail = " WITH SUBJECT = " + literal(key.subject().strip()) + expiry(key.expiry()) + ";";
                yield password ? secret("CREATE CERTIFICATE " + name + " ENCRYPTION BY PASSWORD = ", key.password(),
                        tail) : AdminStatement.of("CREATE CERTIFICATE " + name + tail);
            }
            case ASYMMETRIC -> {
                String head = "CREATE ASYMMETRIC KEY " + name + " WITH ALGORITHM = RSA_3072";
                yield password ? secret(head + " ENCRYPTION BY PASSWORD = ", key.password(), ";")
                        : AdminStatement.of(head + ";");
            }
            case SYMMETRIC -> {
                String head = "CREATE SYMMETRIC KEY " + name + " WITH ALGORITHM = AES_256 ENCRYPTION BY ";
                if (!blank(key.certificate())) {
                    yield AdminStatement.of(head + "CERTIFICATE "
                            + plugin.quoteIdentifier(key.certificate().strip()) + ";");
                }
                if (!password) {
                    throw missing(SqlServerText.KEYS_NEED_PASSWORD);
                }
                yield secret(head + "PASSWORD = ", key.password(), ";");
            }
        };
        return in(key.database(), statement);
    }

    private static String expiry(String date) {
        if (blank(date)) {
            return "";
        }
        try {
            return ", EXPIRY_DATE = '" + LocalDate.parse(date.strip()).format(
                    DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)) + "'";
        } catch (DateTimeParseException e) {
            throw missing(SqlServerText.KEYS_BAD_DATE);
        }
    }

    @Override
    public List<AdminStatement> backup(SecurityKey key, String file, String keyFile, String password) {
        boolean master = key.kind() == KeyKind.MASTER_KEY;
        if (blank(file) || !master && blank(keyFile)) {
            throw missing(SqlServerText.KEYS_NEED_FILES);
        }
        if (blank(password)) {
            throw missing(SqlServerText.KEYS_NEED_PASSWORD);
        }
        AdminStatement statement = master
                ? secret("BACKUP MASTER KEY TO FILE = " + literal(file.strip()) + " ENCRYPTION BY PASSWORD = ",
                        password, ";")
                : secret("BACKUP CERTIFICATE " + plugin.quoteIdentifier(key.name()) + " TO FILE = "
                        + literal(file.strip()) + " WITH PRIVATE KEY (FILE = " + literal(keyFile.strip())
                        + ", ENCRYPTION BY PASSWORD = ", password, ");");
        return in(key.database(), statement);
    }
}
