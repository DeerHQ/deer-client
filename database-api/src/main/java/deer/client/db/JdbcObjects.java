package deer.client.db;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Le letture dell'editor degli oggetti che non riguardano la struttura di
 * una tabella: chi la punta, i suoi permessi, i trigger, le dipendenze e lo
 * spazio occupato. Le prime due usano {@link DatabaseMetaData}, valide per
 * ogni driver; le altre eseguono le query dei plugin.
 */
public final class JdbcObjects {
    private JdbcObjects() {}

    /**
     * Le chiavi esterne di altre tabelle che puntano a questa, con
     * {@link DatabaseMetaData#getExportedKeys}. Le colonne di una chiave
     * composta si raggruppano per tabella e nome del vincolo e si ordinano per
     * {@code KEY_SEQ}; se il nome manca, una chiave nuova comincia a ogni
     * {@code KEY_SEQ} uguale a 1.
     */
    public static List<ReferenceDef> references(DatabaseMetaData md, MetaNode table) throws SQLException {
        record Part(int seq, String column, String refColumn) {}
        final class Group {
            final String schema;
            final String fkTable;
            final String name;
            final String onUpdate;
            final String onDelete;
            final List<Part> parts = new ArrayList<>();

            Group(String schema, String fkTable, String name, String onUpdate, String onDelete) {
                this.schema = schema;
                this.fkTable = fkTable;
                this.name = name;
                this.onUpdate = onUpdate;
                this.onDelete = onDelete;
            }
        }
        Map<String, Group> named = new LinkedHashMap<>();
        List<Group> groups = new ArrayList<>();
        Group lastUnnamed = null;
        JdbcNames owner = JdbcNames.of(md, table.catalog(), table.schema());
        try (ResultSet rs = md.getExportedKeys(table.catalog(), table.schema(), table.name())) {
            while (rs.next()) {
                if (!owner.matches(rs, "PKTABLE_CAT", "PKTABLE_SCHEM")
                        || !table.name().equals(rs.getString("PKTABLE_NAME"))) {
                    continue;
                }
                String schema = rs.getString("FKTABLE_SCHEM");
                if (schema == null) {
                    schema = rs.getString("FKTABLE_CAT");
                }
                String fkTable = rs.getString("FKTABLE_NAME");
                String name = rs.getString("FK_NAME") == null ? "" : rs.getString("FK_NAME");
                int seq = rs.getInt("KEY_SEQ");
                Part part = new Part(seq, rs.getString("FKCOLUMN_NAME"), rs.getString("PKCOLUMN_NAME"));
                String onUpdate = JdbcMetadata.rule(rs.getInt("UPDATE_RULE"), rs.wasNull());
                String onDelete = JdbcMetadata.rule(rs.getInt("DELETE_RULE"), rs.wasNull());
                Group g;
                if (!name.isEmpty()) {
                    String key = schema + "\u0000" + fkTable + "\u0000" + name;
                    g = named.get(key);
                    if (g == null) {
                        g = new Group(schema, fkTable, name, onUpdate, onDelete);
                        named.put(key, g);
                        groups.add(g);
                    }
                } else if (lastUnnamed != null && seq > 1 && lastUnnamed.fkTable.equals(fkTable)
                        && Objects.equals(lastUnnamed.schema, schema)) {
                    g = lastUnnamed;
                } else {
                    g = new Group(schema, fkTable, "", onUpdate, onDelete);
                    groups.add(g);
                    lastUnnamed = g;
                }
                g.parts.add(part);
            }
        }
        List<ReferenceDef> out = new ArrayList<>();
        for (Group g : groups) {
            g.parts.sort((a, b) -> Integer.compare(a.seq(), b.seq()));
            ForeignKeyDef key = new ForeignKeyDef(g.name, g.parts.stream().map(Part::column).toList(),
                    table.schema(), table.name(), g.parts.stream().map(Part::refColumn).toList(), g.onUpdate,
                    g.onDelete);
            out.add(new ReferenceDef(g.schema, g.fkTable, key));
        }
        out.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.table(), b.table()));
        return Collections.unmodifiableList(out);
    }

    /**
     * I permessi concessi su una tabella o vista, con
     * {@link DatabaseMetaData#getTablePrivileges}. Un driver che non li
     * descrive restituisce una lista vuota.
     */
    public static List<GrantDef> grants(DatabaseMetaData md, MetaNode table) throws SQLException {
        List<GrantDef> out = new ArrayList<>();
        JdbcNames owner = JdbcNames.of(md, table.catalog(), table.schema());
        try (ResultSet rs = md.getTablePrivileges(table.catalog(), JdbcNames.pattern(table.schema()),
                JdbcNames.pattern(table.name()))) {
            while (rs.next()) {
                if (!owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")
                        || !table.name().equals(rs.getString("TABLE_NAME"))) {
                    continue;
                }
                out.add(new GrantDef(rs.getString("GRANTEE"), rs.getString("PRIVILEGE"), rs.getString("GRANTOR"),
                        "YES".equalsIgnoreCase(rs.getString("IS_GRANTABLE"))));
            }
        } catch (java.sql.SQLFeatureNotSupportedException e) {
            return List.of();
        }
        return List.copyOf(out);
    }

    /**
     * Lo schema di un oggetto per le query dei plugin: lo schema se c'è,
     * altrimenti il catalogo (i motori in cui il database fa da schema),
     * altrimenti {@code null}.
     */
    public static String schemaOf(MetaNode node) {
        if (node.schema() != null && !node.schema().isEmpty()) {
            return node.schema();
        }
        return node.catalog() == null || node.catalog().isEmpty() ? null : node.catalog();
    }

    /**
     * Esegue una query dei plugin che riceve, a coppie, schema e nome
     * dell'oggetto: il primo parametro è lo schema (di {@link #schemaOf}),
     * il secondo il nome, il terzo di nuovo lo schema e così via. Restituisce
     * le righe come testo, con le colonne nell'ordine della query.
     */
    public static List<List<String>> query(Connection connection, String sql, MetaNode node) throws SQLException {
        List<List<String>> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            int n = placeholders(sql);
            for (int i = 1; i <= n; i++) {
                ps.setString(i, i % 2 == 1 ? schemaOf(node) : node.name());
            }
            try (ResultSet rs = ps.executeQuery()) {
                int columns = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<String> row = new ArrayList<>(columns);
                    for (int i = 1; i <= columns; i++) {
                        row.add(rs.getString(i));
                    }
                    out.add(Collections.unmodifiableList(row));
                }
            }
        }
        return List.copyOf(out);
    }

    /** I trigger dalla query del plugin: nome, momento, evento e testo. */
    public static List<TriggerDef> triggers(Connection connection, String sql, MetaNode table) throws SQLException {
        return query(connection, sql, table).stream().map(r -> new TriggerDef(at(r, 0), at(r, 1), at(r, 2),
                at(r, 3))).toList();
    }

    /** Le dipendenze dalla query del plugin: schema, nome, tipo e direzione. */
    public static List<DependencyDef> dependencies(Connection connection, String sql, MetaNode node)
            throws SQLException {
        return query(connection, sql, node).stream().map(r -> new DependencyDef(at(r, 0), at(r, 1), at(r, 2),
                "USED_BY".equalsIgnoreCase(at(r, 3)))).toList();
    }

    /** Il primo valore numerico della query del plugin, o vuoto se non c'è. */
    public static Optional<Long> size(Connection connection, String sql, MetaNode table) throws SQLException {
        List<List<String>> rows = query(connection, sql, table);
        if (rows.isEmpty() || rows.getFirst().isEmpty() || rows.getFirst().getFirst() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(new java.math.BigDecimal(rows.getFirst().getFirst().strip()).longValue());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** I segnaposto {@code ?} della query, fuori dalle stringhe tra apici e dagli identificatori tra virgolette. */
    static int placeholders(String sql) {
        int n = 0;
        char quote = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '?') {
                n++;
            }
        }
        return n;
    }

    private static String at(List<String> row, int i) {
        return i < row.size() ? row.get(i) : null;
    }
}
