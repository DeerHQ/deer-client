package deer.client.driver.postgresql;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.admin.ConstraintSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/** Vincoli e trigger di PostgreSQL: i vincoli non si disabilitano, quelli {@code NOT VALID} si verificano. */
record PostgresConstraints(DatabasePlugin plugin) implements ConstraintSupport {

    @Override
    public State read(Connection connection, MetaNode table) throws SQLException {
        String sql = "SELECT k.conname, CASE k.contype WHEN 'f' THEN 'R' ELSE upper(k.contype::text) END, a.attname, "
                + "CASE WHEN k.contype = 'c' THEN pg_catalog.pg_get_expr(k.conbin, k.conrelid) END, rn.nspname, "
                + "r.relname, ra.attname, 1, CASE WHEN k.convalidated THEN 1 ELSE 0 END "
                + "FROM pg_catalog.pg_constraint k "
                + "JOIN pg_catalog.pg_class c ON c.oid = k.conrelid "
                + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                + "LEFT JOIN LATERAL unnest(k.conkey) WITH ORDINALITY AS u(num, pos) ON k.contype <> 'c' "
                + "LEFT JOIN pg_catalog.pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = u.num "
                + "LEFT JOIN pg_catalog.pg_class r ON r.oid = k.confrelid "
                + "LEFT JOIN pg_catalog.pg_namespace rn ON rn.oid = r.relnamespace "
                + "LEFT JOIN pg_catalog.pg_attribute ra ON ra.attrelid = k.confrelid AND ra.attnum = k.confkey[u.pos] "
                + "WHERE n.nspname = ? AND c.relname = ? AND k.contype IN ('p', 'u', 'c', 'f') "
                + "ORDER BY k.conname, u.pos";
        return new State(ConstraintSupport.constraints(connection, sql, table.schema(), table.name()),
                ConstraintSupport.triggers(connection, "SELECT n.nspname, t.tgname, "
                        + "CASE WHEN t.tgenabled = 'D' THEN 0 ELSE 1 END FROM pg_catalog.pg_trigger t "
                        + "JOIN pg_catalog.pg_class c ON c.oid = t.tgrelid "
                        + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                        + "WHERE n.nspname = ? AND c.relname = ? AND NOT t.tgisinternal ORDER BY t.tgname",
                        table.schema(), table.name()));
    }

    @Override
    public Optional<String> validateSql(MetaNode table, Constraint c) {
        return Optional.of("ALTER TABLE " + plugin.qualified(table) + " VALIDATE CONSTRAINT "
                + plugin.quoteIdentifier(c.name()));
    }

    @Override
    public Optional<String> triggerSql(MetaNode table, Trigger t, boolean enable) {
        return Optional.of("ALTER TABLE " + plugin.qualified(table) + (enable ? " ENABLE" : " DISABLE")
                + " TRIGGER " + plugin.quoteIdentifier(t.name()));
    }
}
