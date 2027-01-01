package deer.client.driver.mysql;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Le routine di MySQL e MariaDB: le uscite passano da variabili di sessione. */
final class MySqlRoutines implements Routines {
    private final DatabasePlugin plugin;

    MySqlRoutines(DatabasePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<Routine> describe(Connection c, MetaNode node) throws SQLException {
        String database = node.catalog() != null ? node.catalog() : node.schema();
        List<Routine> out = new ArrayList<>();
        String sql = "SELECT ROUTINE_TYPE, DTD_IDENTIFIER FROM information_schema.ROUTINES "
                + "WHERE ROUTINE_SCHEMA = ? AND ROUTINE_NAME = ? ORDER BY ROUTINE_TYPE";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, database);
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean function = "FUNCTION".equals(rs.getString(1));
                    out.add(new Routine(database, null, null, node.name(), function,
                            parameters(c, database, node.name(), rs.getString(1)),
                            function ? rs.getString(2) : null, false));
                }
            }
        }
        return out;
    }

    private static List<Parameter> parameters(Connection c, String database, String name, String type)
            throws SQLException {
        String sql = "SELECT PARAMETER_MODE, PARAMETER_NAME, DTD_IDENTIFIER FROM information_schema.PARAMETERS "
                + "WHERE SPECIFIC_SCHEMA = ? AND SPECIFIC_NAME = ? AND ROUTINE_TYPE = ? AND ORDINAL_POSITION > 0 "
                + "ORDER BY ORDINAL_POSITION";
        List<Parameter> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, database);
            ps.setString(2, name);
            ps.setString(3, type);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String mode = rs.getString(1);
                    Direction direction = "OUT".equals(mode) ? Direction.OUT
                            : "INOUT".equals(mode) ? Direction.INOUT : Direction.IN;
                    out.add(new Parameter(rs.getString(2), rs.getString(3), direction, false, null, true));
                }
            }
        }
        return out;
    }

    @Override
    public Call call(Routine r, List<Argument> arguments) {
        List<String> setup = new ArrayList<>();
        List<String> args = new ArrayList<>();
        List<String> select = new ArrayList<>();
        for (int i = 0; i < r.parameters().size(); i++) {
            Parameter p = r.parameters().get(i);
            Argument a = arguments.get(i);
            String value = p.direction() == Direction.OUT || a.choice() == Choice.NULL ? "NULL"
                    : plugin.stringLiteral(a.choice() == Choice.EMPTY ? "" : a.text());
            if (p.direction() == Direction.IN) {
                args.add(value);
            } else {
                String variable = "@deer_" + i;
                setup.add("SET " + variable + " = " + value);
                args.add(variable);
                select.add(variable + " AS " + plugin.quoteIdentifier(p.name()));
            }
        }
        String target = plugin.quoteIdentifier(r.catalog()) + "." + plugin.quoteIdentifier(r.name())
                + "(" + String.join(", ", args) + ")";
        String call = r.function() ? "SELECT " + target + " AS `return`" : "CALL " + target;
        String query = select.isEmpty() ? null : "SELECT " + String.join(", ", select);
        List<String> script = new ArrayList<>(setup);
        script.add(call);
        if (query != null) {
            script.add(query);
        }
        return new Call(setup, call, List.of(), query, String.join(";\n", script) + ";", null);
    }
}
