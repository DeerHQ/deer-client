package deer.client.driver.postgresql;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Le routine di PostgreSQL: {@code SELECT} per le funzioni, {@code CALL} per le procedure. */
final class PostgresRoutines implements Routines {
    private final DatabasePlugin plugin;

    PostgresRoutines(DatabasePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<Routine> describe(Connection c, MetaNode node) throws SQLException {
        String name = node.name();
        int paren = name.indexOf('(');
        if (paren > 0) {
            name = name.substring(0, paren);
        }
        List<Routine> out = new ArrayList<>();
        String sql = "SELECT p.oid, p.prokind, p.proretset, pg_catalog.format_type(p.prorettype, NULL), "
                + "p.pronargdefaults, p.pronargs FROM pg_catalog.pg_proc p "
                + "JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace "
                + "WHERE n.nspname = ? AND p.proname = ? AND p.prokind IN ('f', 'p') ORDER BY p.oid";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, node.schema());
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean function = "f".equals(rs.getString(2));
                    String returns = rs.getString(4);
                    List<Parameter> parameters = parameters(c, rs.getLong(1), rs.getInt(5));
                    out.add(new Routine(node.catalog(), node.schema(), null, name, function, parameters,
                            function && !"void".equals(returns) ? returns : null, rs.getBoolean(3)));
                }
            }
        }
        return out;
    }

    private static List<Parameter> parameters(Connection c, long oid, int defaults) throws SQLException {
        String sql = "SELECT coalesce(p.proargnames[i], ''), pg_catalog.format_type(t.oid, NULL), "
                + "coalesce(p.proargmodes[i]::text, 'i'), t.typtype::text, coalesce(e.typtype::text, '') "
                + "FROM pg_catalog.pg_proc p "
                + "CROSS JOIN LATERAL pg_catalog.generate_series(1, coalesce("
                + "pg_catalog.array_length(p.proallargtypes, 1), p.pronargs)) i "
                + "JOIN pg_catalog.pg_type t ON t.oid = coalesce(p.proallargtypes[i], p.proargtypes[i - 1]) "
                + "LEFT JOIN pg_catalog.pg_type e ON e.oid = t.typelem AND t.typcategory = 'A' "
                + "WHERE p.oid = ?::oid ORDER BY i";
        List<Parameter> out = new ArrayList<>();
        List<Integer> inputs = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, Long.toString(oid));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String mode = rs.getString(3);
                    if (mode.equals("t")) {
                        continue; // colonna di RETURNS TABLE
                    }
                    Direction direction = switch (mode) {
                        case "o" -> Direction.OUT;
                        case "b" -> Direction.INOUT;
                        default -> Direction.IN;
                    };
                    String type = rs.getString(2);
                    boolean supported = direction == Direction.OUT || type.equals("refcursor")
                            || !rs.getString(4).equals("c") && !rs.getString(4).equals("p")
                                    && !rs.getString(5).equals("c");
                    if (direction != Direction.OUT) {
                        inputs.add(out.size());
                    }
                    out.add(new Parameter(rs.getString(1), type, direction, false, null, supported));
                }
            }
        }
        // I predefiniti sono degli ultimi parametri di ingresso.
        for (int k = Math.max(0, inputs.size() - defaults); k < inputs.size(); k++) {
            int i = inputs.get(k);
            Parameter p = out.get(i);
            out.set(i, new Parameter(p.name(), p.type(), p.direction(), true, null, p.supported()));
        }
        return out;
    }

    @Override
    public Call call(Routine r, List<Argument> arguments) {
        List<String> args = new ArrayList<>();
        boolean named = false;
        for (int i = 0; i < r.parameters().size(); i++) {
            Parameter p = r.parameters().get(i);
            if (p.direction() == Direction.OUT && r.function()) {
                continue;
            }
            Argument a = arguments.get(i);
            if (p.direction() != Direction.OUT && a.choice() == Choice.DEFAULT) {
                named = true; // dopo un parametro saltato servono i nomi
                continue;
            }
            String value = p.direction() == Direction.OUT || a.choice() == Choice.NULL ? "NULL"
                    : plugin.stringLiteral(a.choice() == Choice.EMPTY ? "" : a.text());
            value += "::" + p.type();
            args.add(named && !p.name().isEmpty() ? plugin.quoteIdentifier(p.name()) + " => " + value : value);
        }
        String target = plugin.quoteIdentifier(r.schema()) + "." + plugin.quoteIdentifier(r.name())
                + "(" + String.join(", ", args) + ")";
        String sql;
        if (!r.function()) {
            sql = "CALL " + target;
        } else if (r.setReturning() || r.parameters().stream().anyMatch(p -> p.direction() != Direction.IN)) {
            sql = "SELECT * FROM " + target;
        } else {
            sql = "SELECT " + target + " AS \"return\"";
        }
        // Con i cursori serve una transazione; senza, una procedura può fare COMMIT.
        boolean cursors = "refcursor".equals(r.returnType())
                || r.parameters().stream().anyMatch(p -> p.type().equals("refcursor"));
        return new Call(List.of(), sql, List.of(), null, sql + ";",
                cursors ? cursor -> "FETCH ALL FROM " + plugin.quoteIdentifier(cursor) : null);
    }
}
