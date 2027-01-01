package deer.client.driver.oracle;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.admin.ConstraintSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Vincoli e trigger di Oracle: {@code ENABLE}/{@code DISABLE} e {@code VALIDATE}/{@code NOVALIDATE}. */
record OracleConstraints(DatabasePlugin plugin) implements ConstraintSupport {

    @Override
    public State read(Connection connection, MetaNode table) throws SQLException {
        List<Constraint> constraints = ConstraintSupport.constraints(connection,
                "SELECT c.constraint_name, c.constraint_type, cc.column_name, c.search_condition, r.owner, "
                        + "r.table_name, rc.column_name, DECODE(c.status, 'ENABLED', 1, 0), "
                        + "DECODE(c.validated, 'VALIDATED', 1, 0) FROM all_constraints c "
                        + "LEFT JOIN all_cons_columns cc ON cc.owner = c.owner "
                        + "AND cc.constraint_name = c.constraint_name "
                        + "LEFT JOIN all_constraints r ON r.owner = c.r_owner "
                        + "AND r.constraint_name = c.r_constraint_name "
                        + "LEFT JOIN all_cons_columns rc ON rc.owner = r.owner "
                        + "AND rc.constraint_name = r.constraint_name AND rc.position = cc.position "
                        + "WHERE c.owner = ? AND c.table_name = ? AND c.constraint_type IN ('P', 'U', 'C', 'R') "
                        + "ORDER BY c.constraint_name, cc.position", table.schema(), table.name());
        // I NOT NULL senza nome sono CHECK di sistema: stanno già nelle colonne.
        return new State(constraints.stream().filter(c -> !(c.name().startsWith("SYS_")
                && c.condition().matches("\"[^\"]+\" IS NOT NULL"))).toList(),
                ConstraintSupport.triggers(connection, "SELECT owner, trigger_name, DECODE(status, 'ENABLED', 1, 0) "
                        + "FROM all_triggers WHERE table_owner = ? AND table_name = ? ORDER BY trigger_name",
                        table.schema(), table.name()));
    }

    @Override
    public NullRule nullRule() {
        return NullRule.ALL_NULL_IGNORED;
    }

    @Override
    public Optional<String> enableSql(MetaNode table, Constraint c, boolean check) {
        return alter(table, c, check ? "ENABLE VALIDATE" : "ENABLE NOVALIDATE");
    }

    @Override
    public Optional<String> disableSql(MetaNode table, Constraint c) {
        return alter(table, c, "DISABLE");
    }

    @Override
    public Optional<String> validateSql(MetaNode table, Constraint c) {
        return alter(table, c, "ENABLE VALIDATE");
    }

    private Optional<String> alter(MetaNode table, Constraint c, String action) {
        return Optional.of("ALTER TABLE " + plugin.qualified(table) + " " + action + " CONSTRAINT "
                + plugin.quoteIdentifier(c.name()));
    }

    @Override
    public Optional<String> triggerSql(MetaNode table, Trigger t, boolean enable) {
        return Optional.of("ALTER TRIGGER " + plugin.quoteIdentifier(t.schema()) + "."
                + plugin.quoteIdentifier(t.name()) + (enable ? " ENABLE" : " DISABLE"));
    }
}
