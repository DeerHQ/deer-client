package deer.client.driver.sqlserver;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** Le routine di SQL Server, chiamate con un blocco T-SQL che rilegge uscite e valore di ritorno. */
final class SqlServerRoutines implements Routines {
    private final DatabasePlugin plugin;

    SqlServerRoutines(DatabasePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<Routine> describe(Connection c, MetaNode node) throws SQLException {
        String schema = plugin.quoteIdentifier(node.schema()) + "." + plugin.quoteIdentifier(node.name());
        String full = node.catalog() == null ? schema : plugin.quoteIdentifier(node.catalog()) + "." + schema;
        String db = node.catalog() == null ? "" : plugin.quoteIdentifier(node.catalog()) + ".";
        String sql = "SELECT o.type, p.parameter_id, p.name, t.name, p.max_length, p.precision, p.scale, "
                + "p.is_output, p.is_cursor_ref, t.is_table_type, ts.name "
                + "FROM " + db + "sys.objects o LEFT JOIN " + db + "sys.parameters p ON p.object_id = o.object_id "
                + "LEFT JOIN " + db + "sys.types t ON t.user_type_id = p.user_type_id "
                + "LEFT JOIN " + db + "sys.schemas ts ON ts.schema_id = t.schema_id "
                + "WHERE o.object_id = OBJECT_ID(?) ORDER BY p.parameter_id";
        List<Parameter> parameters = new ArrayList<>();
        String kind = null;
        String returns = null;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, full);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    kind = rs.getString(1).trim();
                    String name = rs.getString(3);
                    if (name == null) {
                        continue;
                    }
                    String type = type(rs.getString(4), rs.getInt(5), rs.getInt(6), rs.getInt(7));
                    if (rs.getInt(2) == 0) {
                        returns = type;
                        continue;
                    }
                    boolean output = rs.getBoolean(8);
                    // Il catalogo non dice se un parametro T-SQL ha un predefinito: si può sempre provare.
                    parameters.add(new Parameter(name, type, output ? Direction.INOUT : Direction.IN, true, null,
                            !rs.getBoolean(9) && !rs.getBoolean(10)));
                }
            }
        }
        if (kind == null) {
            return List.of();
        }
        boolean function = !kind.equals("P") && !kind.equals("PC");
        boolean table = kind.equals("IF") || kind.equals("TF") || kind.equals("FT");
        return List.of(new Routine(node.catalog(), node.schema(), null, node.name(), function, parameters,
                function ? table ? "TABLE" : returns : "int", table));
    }

    private static String type(String name, int length, int precision, int scale) {
        return switch (name) {
            case "varchar", "char", "varbinary", "binary" -> name + "(" + (length < 0 ? "max" : length) + ")";
            case "nvarchar", "nchar" -> name + "(" + (length < 0 ? "max" : length / 2) + ")";
            case "decimal", "numeric" -> name + "(" + precision + "," + scale + ")";
            case "datetime2", "datetimeoffset", "time" -> name + "(" + scale + ")";
            default -> name;
        };
    }

    @Override
    public Call call(Routine r, List<Argument> arguments) {
        String target = plugin.quoteIdentifier(r.schema()) + "." + plugin.quoteIdentifier(r.name());
        if (r.catalog() != null) {
            target = plugin.quoteIdentifier(r.catalog()) + "." + target;
        }
        List<String> declare = new ArrayList<>();
        List<String> args = new ArrayList<>();
        List<String> select = new ArrayList<>();
        for (int i = 0; i < r.parameters().size(); i++) {
            Parameter p = r.parameters().get(i);
            Argument a = arguments.get(i);
            boolean out = p.direction() != Direction.IN;
            String value = switch (a.choice()) {
                case VALUE -> plugin.textLiteral(a.text(), Types.NVARCHAR);
                case EMPTY -> "N''";
                case NULL -> "NULL";
                case DEFAULT -> null;
            };
            if (r.function()) {
                args.add(value == null ? "DEFAULT" : value);
            } else if (out) {
                String variable = "@deer_" + i;
                declare.add("DECLARE " + variable + " " + p.type() + (value == null ? "" : " = " + value) + ";");
                args.add(p.name() + " = " + variable + " OUTPUT");
                select.add(variable + " AS " + plugin.quoteIdentifier(p.name()));
            } else if (value != null) {
                args.add(p.name() + " = " + value);
            }
        }
        String sql;
        if (r.function()) {
            String call = target + "(" + String.join(", ", args) + ")";
            sql = r.setReturning() ? "SELECT * FROM " + call + ";" : "SELECT " + call + " AS [return];";
        } else {
            declare.add("DECLARE @deer_return int;");
            select.addFirst("@deer_return AS [return]");
            sql = String.join("\n", declare) + "\nEXEC @deer_return = " + target
                    + (args.isEmpty() ? "" : " " + String.join(", ", args)) + ";\nSELECT "
                    + String.join(", ", select) + ";";
        }
        return new Call(List.of(), sql, List.of(), null, sql, null);
    }
}
