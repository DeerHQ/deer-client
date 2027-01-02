package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.admin.AssemblyStore;
import deer.client.db.admin.ToolText;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Registrazione, aggiornamento ed esportazione di un assembly. */
final class SqlServerAssemblies implements AssemblyStore {
    private final SqlServerPlugin plugin;

    SqlServerAssemblies(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * @param managed vero se il file è un eseguibile .NET
     * @param strongName vero se ha la firma con nome sicuro
     * @param authenticode vero se ha un certificato allegato
     */
    record Signature(boolean managed, boolean strongName, boolean authenticode) {}

    /** Legge le cartelle dell'intestazione PE, senza eseguire niente. */
    static Signature signature(byte[] file) {
        Signature none = new Signature(false, false, false);
        try {
            ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getShort(0) != 0x5A4D) {
                return none;
            }
            int pe = b.getInt(0x3C);
            if (b.getInt(pe) != 0x4550) {
                return none;
            }
            int sections = b.getShort(pe + 6) & 0xffff;
            int optional = pe + 24;
            int directories = optional + ((b.getShort(optional) & 0xffff) == 0x20b ? 112 : 96);
            boolean certificate = b.getInt(directories + 4 * 8 + 4) > 0;
            int clr = b.getInt(directories + 14 * 8);
            if (clr == 0) {
                return new Signature(false, false, certificate);
            }
            int table = optional + (b.getShort(pe + 20) & 0xffff);
            for (int i = 0; i < sections; i++) {
                int section = table + i * 40;
                int start = b.getInt(section + 12);
                if (clr >= start && clr < start + Math.max(b.getInt(section + 8), b.getInt(section + 16))) {
                    int header = clr - start + b.getInt(section + 20);
                    // Il bit 8 dice che la firma c'è davvero, non solo lo spazio riservato.
                    return new Signature(true, (b.getInt(header + 16) & 8) != 0 && b.getInt(header + 36) > 0,
                            certificate);
                }
            }
            return new Signature(false, false, certificate);
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            return none;
        }
    }

    static String sha512(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public Check check(Connection connection, String name, byte[] content, boolean update) throws SQLException {
        Signature signature = signature(content);
        String hash = sha512(content);
        List<Explanation> notes = new ArrayList<>();
        if (!signature.managed()) {
            notes.add(ToolText.CODE_NOT_MANAGED.text());
        }
        notes.add((signature.strongName() || signature.authenticode() ? ToolText.CODE_SIGNED
                : ToolText.CODE_UNSIGNED).text());
        boolean trusted;
        try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM sys.trusted_assemblies "
                + "WHERE hash = CONVERT(varbinary(64), ?, 2)")) {
            ps.setString(1, hash);
            try (ResultSet rs = ps.executeQuery()) {
                trusted = rs.next() && rs.getInt(1) > 0;
            }
        }
        boolean strict;
        boolean clr;
        boolean trustworthy;
        try (Statement s = connection.createStatement();
                ResultSet rs = s.executeQuery("SELECT ISNULL((SELECT CAST(value_in_use AS int) FROM "
                        + "sys.configurations WHERE name = 'clr strict security'), 0), (SELECT CAST(value_in_use "
                        + "AS int) FROM sys.configurations WHERE name = 'clr enabled'), (SELECT CAST("
                        + "is_trustworthy_on AS int) FROM sys.databases WHERE database_id = DB_ID())")) {
            rs.next();
            strict = rs.getInt(1) == 1;
            clr = rs.getInt(2) == 1;
            trustworthy = rs.getInt(3) == 1;
        }
        boolean refused = strict && !trusted && !trustworthy;
        if (refused) {
            notes.add((signature.strongName() || signature.authenticode() ? ToolText.CODE_REFUSED_SIGNED
                    : ToolText.CODE_REFUSED_UNSIGNED).text());
        }
        if (!clr) {
            notes.add(ToolText.CODE_CLR_OFF.text());
        }
        String statement = (update ? "ALTER" : "CREATE") + " ASSEMBLY " + plugin.quoteIdentifier(name) + " FROM 0x"
                + HexFormat.of().formatHex(content) + (update ? ";" : " WITH PERMISSION_SET = SAFE;");
        String trust = refused ? "EXEC sys.sp_add_trusted_assembly @hash = 0x" + hash + ", @description = N'"
                + name.replace("'", "''") + "';\n" : "";
        return new Check(statement, notes, trust);
    }

    @Override
    public byte[] content(Connection connection, String name) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT f.content FROM sys.assembly_files f "
                + "JOIN sys.assemblies a ON a.assembly_id = f.assembly_id WHERE a.name = ? AND f.file_id = 1")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException(name);
                }
                return rs.getBytes(1);
            }
        }
    }
}
