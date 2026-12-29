package deer.client.driver.sqlserver;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Le descrizioni di tabelle, viste e colonne di SQL Server: non c'è {@code COMMENT ON}, stanno nella
 * proprietà estesa {@code MS_Description}, quella che scrivono e leggono anche gli strumenti di Microsoft.
 */
final class SqlServerComments {
    private static final String PROPERTY = "N'MS_Description'";

    private SqlServerComments() {}

    /**
     * L'istruzione che scrive una descrizione: la aggiunge, la aggiorna se c'è già, la toglie se il testo è
     * vuoto. Le procedure del server rifiutano di aggiungere ciò che c'è e di aggiornare ciò che manca.
     *
     * @param column la colonna, o {@code null} per la tabella o la vista
     */
    static String write(DatabasePlugin plugin, MetaNode table, String column, String comment) {
        String sys = sys(plugin, table);
        String object = "OBJECT_ID(" + literal(plugin.qualified(table)) + ")";
        String exists = "IF EXISTS (SELECT 1 FROM " + sys + ".extended_properties WHERE class = 1 AND major_id = "
                + object + " AND name = " + PROPERTY + " AND minor_id = " + (column == null ? "0"
                        : "(SELECT column_id FROM " + sys + ".columns WHERE object_id = " + object + " AND name = "
                                + literal(column) + ")") + ") EXEC " + sys;
        String where = where(table, column);
        return anySchema(plugin, table, comment.isEmpty() ? exists + ".sp_dropextendedproperty " + PROPERTY + where
                : exists + ".sp_updateextendedproperty " + PROPERTY + ", " + literal(comment) + where + " ELSE EXEC "
                        + sys + ".sp_addextendedproperty " + PROPERTY + ", " + literal(comment) + where);
    }

    /** Come {@link #write} per una tabella appena creata, che di descrizioni non ne ha. */
    private static String add(DatabasePlugin plugin, MetaNode table, String column, String comment) {
        return anySchema(plugin, table, "EXEC " + sys(plugin, table) + ".sp_addextendedproperty " + PROPERTY + ", "
                + literal(comment) + where(table, column));
    }

    /** Le istruzioni da mettere dopo il {@code CREATE TABLE}, una per descrizione. */
    static String afterCreate(DatabasePlugin plugin, TableInfo table) {
        StringBuilder out = new StringBuilder();
        if (!table.comment().isEmpty()) {
            out.append(add(plugin, table.table(), null, table.comment())).append(";\n");
        }
        for (ColumnDef c : table.columns()) {
            if (!c.comment().isEmpty()) {
                out.append(add(plugin, table.table(), c.name(), c.comment())).append(";\n");
            }
        }
        return out.isEmpty() ? "" : "\n" + out;
    }

    private static String where(MetaNode table, String column) {
        return ", N'SCHEMA', " + (named(table) ? literal(table.schema()) : "@schema") + ", "
                + (table.kind() == MetaKind.VIEW ? "N'VIEW'" : "N'TABLE'") + ", " + literal(table.name())
                + (column == null ? "" : ", N'COLUMN', " + literal(column));
    }

    /** Senza lo schema nel nome, lo dice il server: la procedura lo vuole. */
    private static String anySchema(DatabasePlugin plugin, MetaNode table, String sql) {
        if (named(table)) {
            return sql;
        }
        String dynamic = SqlServerPlugin.dynamic("DECLARE @schema sysname = OBJECT_SCHEMA_NAME(OBJECT_ID("
                + literal(plugin.qualified(table)) + ")); " + sql);
        return dynamic.substring(0, dynamic.length() - 1);
    }

    private static boolean named(MetaNode table) {
        return table.schema() != null && !table.schema().isEmpty();
    }

    private static String literal(String text) {
        return SqlServerPlugin.nLiteral(text);
    }

    private static String sys(DatabasePlugin plugin, MetaNode table) {
        return table.catalog() == null || table.catalog().isEmpty() ? "sys"
                : plugin.quoteIdentifier(table.catalog()) + ".sys";
    }

    /** Le tabelle con le loro descrizioni: il driver non le dà. */
    static List<TableInfo> read(Connection connection, String sys, String schema, String table,
            List<TableInfo> tables) throws SQLException {
        Map<String, Map<String, String>> found = new HashMap<>();
        String sql = "SELECT o.name, COALESCE(c.name, N''), CAST(e.value AS nvarchar(4000)) FROM " + sys
                + ".extended_properties e JOIN " + sys + ".objects o ON o.object_id = e.major_id JOIN " + sys
                + ".schemas s ON s.schema_id = o.schema_id LEFT JOIN " + sys + ".columns c ON c.object_id = e.major_id "
                + "AND c.column_id = e.minor_id WHERE e.class = 1 AND e.name = " + PROPERTY
                + " AND (e.minor_id = 0 OR c.column_id IS NOT NULL) AND s.name = COALESCE(?, SCHEMA_NAME())"
                + (table == null ? "" : " AND o.name = ?");
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, schema == null || schema.isEmpty() ? null : schema);
            if (table != null) {
                ps.setString(2, table);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    found.computeIfAbsent(rs.getString(1), t -> new HashMap<>()).put(rs.getString(2), rs.getString(3));
                }
            }
        }
        return tables.stream().map(t -> with(t, found.getOrDefault(t.table().name(), Map.of()))).toList();
    }

    private static TableInfo with(TableInfo t, Map<String, String> comments) {
        if (comments.isEmpty()) {
            return t;
        }
        List<ColumnDef> columns = t.columns().stream().map(c -> new ColumnDef(c.name(), c.typeName(), c.jdbcType(),
                c.size(), c.scale(), c.nullable(), c.defaultValue(), c.autoIncrement(),
                comments.getOrDefault(c.name(), c.comment()), c.ordinal(), c.generated(), c.generation())).toList();
        return new TableInfo(t.table(), columns, t.primaryKey(), t.foreignKeys(), t.indexes(),
                comments.getOrDefault("", t.comment()), t.binaryTextOrder(), t.primaryKeyName());
    }
}
