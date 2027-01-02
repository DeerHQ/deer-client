package deer.client.driver.sqlserver;

import deer.client.core.ExplainedArgumentException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.security.ColumnProtection;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;

/** Always Encrypted con il fornitore Java Key Store del driver, e l'attivazione di TDE. */
final class SqlServerColumnProtection implements ColumnProtection {
    private static final String PROVIDER = "MSSQL_JAVA_KEYSTORE";
    private static final Set<String> TYPES = Set.of("int", "bigint", "smallint", "tinyint", "bit", "char",
            "varchar", "nchar", "nvarchar", "decimal", "numeric", "date", "datetime2", "float", "real", "binary",
            "varbinary", "uniqueidentifier");
    private static final int BATCH = 500;
    private static final String COPY = "dc_cifrata";

    private final SqlServerPlugin plugin;

    SqlServerColumnProtection(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public Map<String, String> connectionProperties(String keyStore, char[] password) {
        // Senza sendStringParametersAsUnicode=false un testo per una colonna varchar partirebbe come nvarchar.
        return Map.of("columnEncryptionSetting", "Enabled", "keyStoreAuthentication", "JavaKeyStorePassword",
                "keyStoreLocation", keyStore, "keyStoreSecret", new String(password),
                "sendStringParametersAsUnicode", "false");
    }

    @Override
    public List<String> columnKeys(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT name FROM sys.column_encryption_keys ORDER BY name")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> createKeys(Connection c, String keyStore, char[] password, String alias,
            String masterKey, String columnKey) throws SQLException {
        if (alias.isBlank() || masterKey.isBlank() || columnKey.isBlank()) {
            throw new ExplainedArgumentException(SqlServerText.KEYS_NEED_NAME.text());
        }
        byte[] plain = new byte[32];
        new SecureRandom().nextBytes(plain);
        byte[] encrypted;
        try {
            ColumnKeyStore.ensure(Path.of(keyStore), password, alias);
            // Il driver non è fra le dipendenze di compilazione: si prende da chi ha aperto la connessione.
            Class<?> provider = Class.forName(
                    "com.microsoft.sqlserver.jdbc.SQLServerColumnEncryptionJavaKeyStoreProvider", true,
                    c.getMetaData().getClass().getClassLoader());
            Object p = provider.getConstructor(String.class, char[].class).newInstance(keyStore, password.clone());
            encrypted = (byte[]) provider.getMethod("encryptColumnEncryptionKey", String.class, String.class,
                    byte[].class).invoke(p, alias, "RSA_OAEP", plain);
        } catch (IOException | GeneralSecurityException | ReflectiveOperationException e) {
            throw new ExplainedArgumentException(SqlServerText.PROTECT_KEYSTORE.text());
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        String master = plugin.quoteIdentifier(masterKey.strip());
        return List.of(
                AdminStatement.of("CREATE COLUMN MASTER KEY " + master + " WITH (KEY_STORE_PROVIDER_NAME = N'"
                        + PROVIDER + "', KEY_PATH = " + literal(alias) + ");"),
                AdminStatement.of("CREATE COLUMN ENCRYPTION KEY " + plugin.quoteIdentifier(columnKey.strip())
                        + " WITH VALUES (COLUMN_MASTER_KEY = " + master + ", ALGORITHM = 'RSA_OAEP', "
                        + "ENCRYPTED_VALUE = 0x" + HexFormat.of().formatHex(encrypted) + ");"));
    }

    private static String literal(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    /** Ciò che serve sapere della colonna e della sua tabella. */
    private record Info(String table, String type, String collation, boolean nullable, List<String> key) {}

    private Info inspect(Connection c, Column column) throws SQLException {
        String table = plugin.quoteIdentifier(column.schema()) + "." + plugin.quoteIdentifier(column.table());
        String type;
        String collation;
        boolean nullable;
        try (PreparedStatement ps = c.prepareStatement("SELECT t.name, c.max_length, c.precision, c.scale, "
                + "c.collation_name, c.is_nullable, c.is_identity, c.is_computed, c.encryption_type, "
                + "CASE WHEN c.default_object_id <> 0 "
                + "OR EXISTS (SELECT 1 FROM sys.index_columns i WHERE i.object_id = c.object_id AND i.column_id = c.column_id) "
                + "OR EXISTS (SELECT 1 FROM sys.foreign_key_columns f WHERE f.parent_object_id = c.object_id AND f.parent_column_id = c.column_id) "
                + "OR EXISTS (SELECT 1 FROM sys.sql_expression_dependencies d WHERE d.referenced_id = c.object_id AND d.referenced_minor_id = c.column_id) "
                + "OR EXISTS (SELECT 1 FROM sys.stats_columns sc JOIN sys.stats s ON s.object_id = sc.object_id AND s.stats_id = sc.stats_id "
                + "WHERE sc.object_id = c.object_id AND sc.column_id = c.column_id AND s.user_created = 1) "
                + "THEN 1 ELSE 0 END, "
                + "CASE WHEN EXISTS (SELECT 1 FROM sys.triggers g WHERE g.parent_id = c.object_id) THEN 1 ELSE 0 END "
                + "FROM sys.columns c JOIN sys.types t ON t.user_type_id = c.user_type_id "
                + "WHERE c.object_id = OBJECT_ID(?) AND c.name = ?")) {
            ps.setString(1, table);
            ps.setString(2, column.column());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getBoolean(7) || rs.getBoolean(8) || rs.getObject(9) != null) {
                    throw new ExplainedArgumentException(SqlServerText.PROTECT_COLUMN.text());
                }
                String name = rs.getString(1);
                if (!TYPES.contains(name)) {
                    throw new ExplainedArgumentException(SqlServerText.PROTECT_TYPE.text());
                }
                if (rs.getBoolean(10)) {
                    throw new ExplainedArgumentException(SqlServerText.PROTECT_DEPENDS.text());
                }
                if (rs.getBoolean(11)) {
                    throw new ExplainedArgumentException(SqlServerText.PROTECT_TABLE.text());
                }
                type = declared(name, rs.getInt(2), rs.getInt(3), rs.getInt(4));
                collation = Objects.requireNonNullElse(rs.getString(5), "");
                nullable = rs.getBoolean(6);
            }
        }
        List<String> key = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT c.name FROM sys.indexes i "
                + "JOIN sys.index_columns k ON k.object_id = i.object_id AND k.index_id = i.index_id "
                + "JOIN sys.columns c ON c.object_id = k.object_id AND c.column_id = k.column_id "
                + "WHERE i.object_id = OBJECT_ID(?) AND i.is_primary_key = 1 ORDER BY k.key_ordinal")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    key.add(plugin.quoteIdentifier(rs.getString(1)));
                }
            }
        }
        if (key.isEmpty()) {
            throw new ExplainedArgumentException(SqlServerText.PROTECT_TABLE.text());
        }
        return new Info(table, type, collation, nullable, key);
    }

    static String declared(String type, int bytes, int precision, int scale) {
        return switch (type) {
            case "char", "varchar", "binary", "varbinary" -> type + "(" + (bytes < 0 ? "max" : bytes) + ")";
            case "nchar", "nvarchar" -> type + "(" + (bytes < 0 ? "max" : bytes / 2) + ")";
            case "decimal", "numeric" -> type + "(" + precision + "," + scale + ")";
            case "datetime2" -> type + "(" + scale + ")";
            case "float" -> type + "(" + precision + ")";
            default -> type;
        };
    }

    /** La collation binaria che la cifratura deterministica chiede, vicina a quella della colonna. */
    static String binary(String collation) {
        if (collation.startsWith("SQL_")) {
            return "Latin1_General_BIN2";
        }
        return Pattern.compile("_(CI|CS|BIN)(_.*)?$|_BIN$").matcher(collation).replaceFirst("_BIN2");
    }

    private String definition(Info info, Column column, boolean deterministic) {
        String collation = info.collation().isEmpty() ? ""
                : " COLLATE " + (deterministic ? binary(info.collation()) : info.collation());
        return info.type() + collation + " ENCRYPTED WITH (COLUMN_ENCRYPTION_KEY = "
                + plugin.quoteIdentifier(column.key()) + ", ENCRYPTION_TYPE = "
                + (deterministic ? "DETERMINISTIC" : "RANDOMIZED") + ", ALGORITHM = 'AEAD_AES_256_CBC_HMAC_SHA_256')";
    }

    private List<String> steps(Info info, Column column) {
        String name = plugin.quoteIdentifier(column.column());
        String definition = definition(info, column, column.deterministic());
        List<String> out = new ArrayList<>();
        out.add("ALTER TABLE " + info.table() + " ADD " + COPY + " " + definition + " NULL;");
        out.add("ALTER TABLE " + info.table() + " DROP COLUMN " + name + ";");
        out.add("EXEC sp_rename " + literal(info.table() + "." + COPY) + ", " + literal(column.column())
                + ", 'COLUMN';");
        if (!info.nullable()) {
            out.add("ALTER TABLE " + info.table() + " ALTER COLUMN " + name + " " + definition + " NOT NULL;");
        }
        return out;
    }

    private static long number(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Override
    public Estimate estimate(Connection c, Column column) throws SQLException {
        Info info = inspect(c, column);
        String name = plugin.quoteIdentifier(column.column());
        long rows = number(c, "SELECT COUNT_BIG(*) FROM " + info.table());
        long average = number(c, "SELECT COALESCE(AVG(CAST(DATALENGTH(" + name + ") AS bigint)), 0) FROM "
                + info.table());
        long start = System.nanoTime();
        long sample = 0;
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT TOP (1000) " + name + " FROM " + info.table())) {
            while (rs.next()) {
                sample++;
            }
        }
        // Lettura, scrittura e rilettura di verifica: circa quattro volte la sola lettura.
        long seconds = sample == 0 ? 0 : Math.max(1, (System.nanoTime() - start) * 4 * rows / sample / 1_000_000_000L);
        List<String> script = steps(info, column);
        script.add(1, "-- copia dei valori cifrati dal client, a blocchi, e verifica");
        return new Estimate(rows, rows * (49 + (average / 16 + 1) * 16), seconds, String.join("\n", script));
    }

    @Override
    public long encrypt(Connection c, Column column, LongConsumer copied, BooleanSupplier cancelled)
            throws SQLException {
        Info info = inspect(c, column);
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        boolean done = false;
        try (Statement st = c.createStatement()) {
            st.execute("SELECT TOP (0) 1 FROM " + info.table() + " WITH (TABLOCKX, HOLDLOCK)");
            long rows = number(c, "SELECT COUNT_BIG(*) FROM " + info.table());
            List<String> steps = steps(info, column);
            st.execute(steps.getFirst());
            long total = copy(c, info, plugin.quoteIdentifier(column.column()), copied, cancelled);
            verify(c, info, plugin.quoteIdentifier(column.column()), rows);
            for (String sql : steps.subList(1, steps.size())) {
                st.execute(sql);
            }
            c.commit();
            done = true;
            return total;
        } finally {
            if (!done) {
                c.rollback();
            }
            c.setAutoCommit(auto);
        }
    }

    private long copy(Connection c, Info info, String name, LongConsumer copied, BooleanSupplier cancelled)
            throws SQLException {
        String keys = String.join(", ", info.key());
        String select = "SELECT TOP (" + BATCH + ") " + keys + ", " + name + " FROM " + info.table() + " WHERE "
                + name + " IS NOT NULL AND " + COPY + " IS NULL";
        String update = "UPDATE " + info.table() + " SET " + COPY + " = ? WHERE "
                + String.join(" = ? AND ", info.key()) + " = ?";
        long total = 0;
        while (true) {
            if (cancelled.getAsBoolean()) {
                throw new ExplainedArgumentException(SqlServerText.PROTECT_CANCELLED.text());
            }
            int batch = 0;
            try (PreparedStatement write = c.prepareStatement(update)) {
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(select)) {
                    var md = rs.getMetaData();
                    int columns = md.getColumnCount();
                    while (rs.next()) {
                        // Prima il valore da cifrare (l'ultima colonna), poi la chiave.
                        for (int i = 0; i < columns; i++) {
                            int from = i == 0 ? columns : i;
                            int type = md.getColumnType(from);
                            Object value = type == Types.TIMESTAMP ? rs.getTimestamp(from) : rs.getObject(from);
                            set(write, i + 1, type, md.getColumnTypeName(from), md.getPrecision(from),
                                    md.getScale(from), value);
                        }
                        write.addBatch();
                        batch++;
                    }
                }
                if (batch == 0) {
                    return total;
                }
                write.executeBatch();
            }
            total += batch;
            copied.accept(total);
        }
    }

    private void verify(Connection c, Info info, String name, long rows) throws SQLException {
        long found = 0;
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT " + name + ", " + COPY + " FROM " + info.table())) {
            boolean time = rs.getMetaData().getColumnType(1) == Types.TIMESTAMP;
            while (rs.next()) {
                Object before = time ? rs.getTimestamp(1) : rs.getObject(1);
                Object after = time ? rs.getTimestamp(2) : rs.getObject(2);
                boolean same = before instanceof byte[] a && after instanceof byte[] b ? Arrays.equals(a, b)
                        : Objects.equals(before, after);
                if (!same) {
                    throw new ExplainedArgumentException(SqlServerText.PROTECT_VERIFY.text());
                }
                found++;
            }
        }
        if (found != rows) {
            throw new ExplainedArgumentException(SqlServerText.PROTECT_VERIFY.text());
        }
    }

    @Override
    public void bind(PreparedStatement ps, String sql, List<String> values) throws SQLException {
        // Il server non sa descrivere i parametri che toccano colonne protette: il tipo si legge dal catalogo.
        List<String> names = ParameterColumns.of(sql);
        Map<String, Declared> known = protectedColumns(ps.getConnection(), sql);
        for (int i = 1; i <= values.size(); i++) {
            String name = i <= names.size() ? names.get(i - 1) : "";
            Declared d = known.getOrDefault(name.toLowerCase(Locale.ROOT), Declared.TEXT);
            set(ps, i, d.type(), d.name(), d.precision(), d.scale(), values.get(i - 1));
        }
    }

    /** Il tipo di una colonna; un testo qualunque per le altre, che il server converte da sé. */
    private record Declared(int type, String name, int precision, int scale) {
        static final Declared TEXT = new Declared(Types.NVARCHAR, "nvarchar", 0, 0);
    }

    /** Le colonne protette delle tabelle nominate nell'istruzione, per nome in minuscolo. */
    private static Map<String, Declared> protectedColumns(Connection c, String sql) throws SQLException {
        Map<String, Declared> out = new HashMap<>();
        String text = sql.toLowerCase(Locale.ROOT);
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT c.name, t.name, c.precision, c.scale, o.name "
                        + "FROM sys.columns c JOIN sys.types t ON t.user_type_id = c.user_type_id "
                        + "JOIN sys.objects o ON o.object_id = c.object_id WHERE c.encryption_type IS NOT NULL")) {
            while (rs.next()) {
                if (text.contains(rs.getString(5).toLowerCase(Locale.ROOT))) {
                    String type = rs.getString(2);
                    out.put(rs.getString(1).toLowerCase(Locale.ROOT),
                            new Declared(jdbcType(type), type, rs.getInt(3), rs.getInt(4)));
                }
            }
        }
        return out;
    }

    static int jdbcType(String type) {
        return switch (type) {
            case "int" -> Types.INTEGER;
            case "bigint" -> Types.BIGINT;
            case "smallint" -> Types.SMALLINT;
            case "tinyint" -> Types.TINYINT;
            case "bit" -> Types.BIT;
            case "char", "uniqueidentifier" -> Types.CHAR;
            case "varchar" -> Types.VARCHAR;
            case "nchar" -> Types.NCHAR;
            case "decimal", "numeric" -> Types.DECIMAL;
            case "date" -> Types.DATE;
            case "datetime2" -> Types.TIMESTAMP;
            case "float" -> Types.DOUBLE;
            case "real" -> Types.REAL;
            case "binary" -> Types.BINARY;
            case "varbinary" -> Types.VARBINARY;
            default -> Types.NVARCHAR;
        };
    }

    /** Il valore con il tipo esatto della colonna: la cifratura non ammette conversioni sul server. */
    private static void set(PreparedStatement ps, int i, int type, String typeName, int precision, int scale,
            Object value) throws SQLException {
        if (value == null) {
            ps.setNull(i, type);
            return;
        }
        String text = value.toString();
        try {
            if ("uniqueidentifier".equalsIgnoreCase(typeName)) {
                driver(ps, "setUniqueIdentifier", new Class<?>[] {int.class, String.class}, i, text);
                return;
            }
            switch (type) {
                case Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR -> ps.setNString(i, text);
                case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR -> ps.setString(i, text);
                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> ps.setBytes(i, value instanceof byte[] b ? b
                        : HexFormat.of().parseHex(text.startsWith("0x") ? text.substring(2) : text));
                case Types.DECIMAL, Types.NUMERIC -> driver(ps, "setBigDecimal",
                        new Class<?>[] {int.class, BigDecimal.class, int.class, int.class}, i, new BigDecimal(text),
                        precision, scale);
                case Types.TIMESTAMP -> driver(ps, "setTimestamp",
                        new Class<?>[] {int.class, Timestamp.class, int.class}, i,
                        value instanceof Timestamp t ? t : Timestamp.valueOf(text.replace('T', ' ')), scale);
                case Types.DATE -> ps.setDate(i, Date.valueOf(text));
                case Types.BIT, Types.BOOLEAN -> ps.setBoolean(i, text.equals("1") || text.equalsIgnoreCase("true"));
                case Types.BIGINT -> ps.setLong(i, Long.parseLong(text));
                case Types.INTEGER -> ps.setInt(i, Integer.parseInt(text));
                case Types.SMALLINT, Types.TINYINT -> ps.setShort(i, Short.parseShort(text));
                case Types.REAL -> ps.setFloat(i, Float.parseFloat(text));
                case Types.FLOAT, Types.DOUBLE -> ps.setDouble(i, Double.parseDouble(text));
                default -> ps.setObject(i, value, type);
            }
        } catch (IllegalArgumentException e) {
            throw new SQLException("Valore non valido per " + typeName + " nel parametro " + i, "22018", e);
        }
    }

    /** Un metodo in più del driver, per dire precisione e scala. */
    private static void driver(PreparedStatement ps, String method, Class<?>[] types, Object... args)
            throws SQLException {
        try {
            ps.getClass().getMethod(method, types).invoke(ps, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause() instanceof SQLException s ? s : new SQLException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new SQLException(e);
        }
    }

    @Override
    public String thumbprint(Connection c, String certificate) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT thumbprint FROM master.sys.certificates WHERE name = ?")) {
            ps.setString(1, certificate);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? HexFormat.of().formatHex(rs.getBytes(1)) : "";
            }
        }
    }

    @Override
    public boolean verifyCopy(Connection test, String file, String keyFile, char[] password, String thumbprint)
            throws SQLException {
        String name = "dc_verifica_" + UUID.randomUUID().toString().substring(0, 8);
        String secret = new String(password);
        String before = test.getCatalog();
        test.setCatalog("master");
        try (Statement st = test.createStatement()) {
            st.execute("CREATE CERTIFICATE " + name + " FROM FILE = " + literal(file)
                    + " WITH PRIVATE KEY (FILE = " + literal(keyFile) + ", DECRYPTION BY PASSWORD = "
                    + literal(secret) + ")");
            try {
                return !thumbprint.isEmpty() && thumbprint.equals(thumbprint(test, name));
            } finally {
                st.execute("DROP CERTIFICATE " + name);
            }
        } catch (SQLException e) {
            // Il messaggio del server può ripetere l'istruzione, con la password.
            String message = String.valueOf(e.getMessage());
            throw new SQLException(secret.isEmpty() ? message : message.replace(secret, AdminStatement.MASK),
                    e.getSQLState(), e.getErrorCode());
        } finally {
            test.setCatalog(before);
        }
    }

    @Override
    public List<AdminStatement> encryptDatabase(String database, String certificate) {
        String db = plugin.quoteIdentifier(database);
        return List.of(AdminStatement.of("USE " + db + ";"),
                AdminStatement.of("IF NOT EXISTS (SELECT 1 FROM sys.dm_database_encryption_keys "
                        + "WHERE database_id = DB_ID()) CREATE DATABASE ENCRYPTION KEY WITH ALGORITHM = AES_256 "
                        + "ENCRYPTION BY SERVER CERTIFICATE " + plugin.quoteIdentifier(certificate) + ";"),
                AdminStatement.of("ALTER DATABASE " + db + " SET ENCRYPTION ON;"));
    }
}
