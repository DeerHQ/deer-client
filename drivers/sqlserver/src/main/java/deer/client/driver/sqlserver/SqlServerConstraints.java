package deer.client.driver.sqlserver;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.admin.ConstraintSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/** Vincoli e trigger di SQL Server: {@code NOCHECK} disabilita, {@code WITH CHECK} torna a fidarsi delle righe. */
record SqlServerConstraints(DatabasePlugin plugin) implements ConstraintSupport {

    @Override
    public State read(Connection connection, MetaNode table) throws SQLException {
        // I cataloghi sys sono del database corrente: quello della tabella si scrive davanti.
        String db = table.catalog() == null || table.catalog().isEmpty() ? ""
                : plugin.quoteIdentifier(table.catalog()) + ".";
        String from = " JOIN " + db + "sys.tables t ON t.object_id = x.parent_object_id JOIN " + db
                + "sys.schemas s ON s.schema_id = t.schema_id ";
        String where = "WHERE s.name = ? AND t.name = ?";
        String sql = "SELECT x.name, 'C', NULL, SUBSTRING(x.definition, 1, 4000), NULL, NULL, NULL, "
                + "1 - x.is_disabled, 1 - x.is_not_trusted, 0 AS n FROM " + db + "sys.check_constraints x" + from
                + where
                + " UNION ALL SELECT x.name, CASE x.type WHEN 'PK' THEN 'P' ELSE 'U' END, c.name, NULL, NULL, NULL, "
                + "NULL, 1 - i.is_disabled, 1, ic.key_ordinal FROM " + db + "sys.key_constraints x" + from
                + "JOIN " + db + "sys.indexes i ON i.object_id = x.parent_object_id AND i.index_id = x.unique_index_id "
                + "JOIN " + db + "sys.index_columns ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id "
                + "AND ic.key_ordinal > 0 JOIN " + db + "sys.columns c ON c.object_id = ic.object_id "
                + "AND c.column_id = ic.column_id " + where
                + " UNION ALL SELECT x.name, 'R', c.name, NULL, rs.name, rt.name, rc.name, 1 - x.is_disabled, "
                + "1 - x.is_not_trusted, k.constraint_column_id FROM " + db + "sys.foreign_keys x" + from
                + "JOIN " + db + "sys.foreign_key_columns k ON k.constraint_object_id = x.object_id "
                + "JOIN " + db + "sys.columns c ON c.object_id = k.parent_object_id "
                + "AND c.column_id = k.parent_column_id "
                + "JOIN " + db + "sys.tables rt ON rt.object_id = k.referenced_object_id "
                + "JOIN " + db + "sys.schemas rs ON rs.schema_id = rt.schema_id "
                + "JOIN " + db + "sys.columns rc ON rc.object_id = k.referenced_object_id "
                + "AND rc.column_id = k.referenced_column_id " + where + " ORDER BY 1, 10";
        Object[] args = {table.schema(), table.name(), table.schema(), table.name(), table.schema(), table.name()};
        return new State(ConstraintSupport.constraints(connection, sql, args),
                ConstraintSupport.triggers(connection, "SELECT s.name, x.name, 1 - x.is_disabled FROM " + db
                        + "sys.triggers x JOIN " + db + "sys.tables t ON t.object_id = x.parent_id JOIN " + db
                        + "sys.schemas s ON s.schema_id = t.schema_id " + where + " ORDER BY x.name",
                        table.schema(), table.name()));
    }

    @Override
    public NullRule nullRule() {
        return NullRule.NULLS_EQUAL;
    }

    @Override
    public Optional<String> enableSql(MetaNode table, Constraint c, boolean check) {
        return alter(table, c, (check ? "WITH CHECK" : "WITH NOCHECK") + " CHECK");
    }

    @Override
    public Optional<String> disableSql(MetaNode table, Constraint c) {
        return alter(table, c, "NOCHECK");
    }

    @Override
    public Optional<String> validateSql(MetaNode table, Constraint c) {
        return alter(table, c, "WITH CHECK CHECK");
    }

    /** Solo {@code CHECK} e chiavi esterne si accendono e si spengono. */
    private Optional<String> alter(MetaNode table, Constraint c, String action) {
        return c.kind() == Kind.CHECK || c.kind() == Kind.FOREIGN_KEY
                ? Optional.of("ALTER TABLE " + plugin.qualified(table) + " " + action + " CONSTRAINT "
                        + plugin.quoteIdentifier(c.name()))
                : Optional.empty();
    }

    @Override
    public Optional<String> triggerSql(MetaNode table, Trigger t, boolean enable) {
        return Optional.of((enable ? "ENABLE" : "DISABLE") + " TRIGGER " + plugin.quoteIdentifier(t.schema()) + "."
                + plugin.quoteIdentifier(t.name()) + " ON " + plugin.qualified(table));
    }
}
