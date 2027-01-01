package deer.client.driver.oracle;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Le routine di Oracle, anche dei package, chiamate con un blocco PL/SQL anonimo. */
final class OracleRoutines implements Routines {
    /** {@code OracleTypes.CURSOR}: il driver non è fra le dipendenze di compilazione. */
    private static final int CURSOR = -10;
    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");
    private static final Set<String> NUMBERS = Set.of("NUMBER", "INTEGER", "FLOAT", "BINARY_INTEGER", "PLS_INTEGER",
            "BINARY_FLOAT", "BINARY_DOUBLE");
    private static final Set<String> TEXTS = Set.of("VARCHAR2", "NVARCHAR2", "CHAR", "NCHAR", "RAW");
    private static final Set<String> OTHERS = Set.of("DATE", "CLOB", "NCLOB", "REF CURSOR", "ROWID");

    private final DatabasePlugin plugin;

    OracleRoutines(DatabasePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<Routine> describe(Connection c, MetaNode node) throws SQLException {
        boolean pack = node.kind() == MetaKind.PACKAGE;
        String sql = "SELECT p.procedure_name, p.subprogram_id, a.argument_name, a.position, a.data_type, a.in_out, "
                + "a.defaulted FROM all_procedures p LEFT JOIN all_arguments a ON a.object_id = p.object_id "
                + "AND a.subprogram_id = p.subprogram_id AND a.data_level = 0 "
                + "WHERE p.owner = ? AND p.object_name = ? AND "
                + (pack ? "p.object_type = 'PACKAGE' AND p.procedure_name IS NOT NULL "
                        : "p.object_type IN ('PROCEDURE', 'FUNCTION') ")
                + "ORDER BY p.procedure_name, p.subprogram_id, a.sequence";
        Map<String, List<Parameter>> parameters = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Parameter> returns = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, node.schema());
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString(1) + "/" + rs.getInt(2);
                    names.put(key, pack ? rs.getString(1) : node.name());
                    List<Parameter> list = parameters.computeIfAbsent(key, k -> new ArrayList<>());
                    String type = rs.getString(5);
                    if (type == null) {
                        continue; // routine senza parametri
                    }
                    boolean supported = NUMBERS.contains(type) || TEXTS.contains(type) || OTHERS.contains(type)
                            || type.startsWith("TIMESTAMP");
                    Direction direction = switch (rs.getString(6)) {
                        case "OUT" -> Direction.OUT;
                        case "IN/OUT" -> Direction.INOUT;
                        default -> Direction.IN;
                    };
                    // Un cursore in ingresso non si scrive in un campo di testo.
                    supported &= direction == Direction.OUT || !type.equals("REF CURSOR");
                    String argument = rs.getString(3);
                    Parameter p = new Parameter(argument == null ? "" : argument, type, direction,
                            "Y".equals(rs.getString(7)), null, supported);
                    if (rs.getInt(4) == 0) {
                        returns.put(key, p);
                    } else {
                        list.add(p);
                    }
                }
            }
        }
        List<Routine> out = new ArrayList<>();
        parameters.forEach((key, list) -> {
            Parameter result = returns.get(key);
            // Un ritorno non gestito si segna come parametro, così la chiamata si apre nell'editor.
            if (result != null && !result.supported()) {
                list.add(new Parameter("RETURN", result.type(), Direction.OUT, false, null, false));
            }
            out.add(new Routine(node.catalog(), node.schema(), pack ? node.name() : null, names.get(key),
                    result != null, list, result == null ? null : result.type(), false));
        });
        return out;
    }

    private String value(Parameter p, Argument a) {
        if (a.choice() == Choice.NULL) {
            return "NULL";
        }
        String text = a.choice() == Choice.EMPTY ? "" : a.text();
        if (NUMBERS.contains(p.type()) && NUMBER.matcher(text.strip()).matches()) {
            return text.strip();
        }
        String literal = plugin.stringLiteral(text);
        if (p.type().equals("DATE")) {
            return "TO_DATE(" + literal + ", 'YYYY-MM-DD HH24:MI:SS')";
        }
        return p.type().equals("TIMESTAMP") ? "TO_TIMESTAMP(" + literal + ", 'YYYY-MM-DD HH24:MI:SS.FF')" : literal;
    }

    private static String declared(String type) {
        if (type.equals("REF CURSOR")) {
            return "SYS_REFCURSOR";
        }
        return TEXTS.contains(type) ? type + (type.equals("CHAR") || type.equals("NCHAR") ? "(2000)" : "(32767)")
                : type;
    }

    private static Out out(String name, String type) {
        if (type.equals("REF CURSOR")) {
            return new Out(name, CURSOR, true);
        }
        int jdbc = NUMBERS.contains(type) ? Types.NUMERIC
                : type.equals("DATE") || type.startsWith("TIMESTAMP") ? Types.TIMESTAMP
                : type.endsWith("CLOB") ? Types.CLOB : Types.VARCHAR;
        return new Out(name, jdbc, false);
    }

    @Override
    public Call call(Routine r, List<Argument> arguments) {
        StringBuilder declare = new StringBuilder();
        List<String> args = new ArrayList<>();
        List<Out> outs = new ArrayList<>();
        List<String> variables = new ArrayList<>();
        for (int i = 0; i < r.parameters().size(); i++) {
            Parameter p = r.parameters().get(i);
            Argument a = arguments.get(i);
            String name = plugin.quoteIdentifier(p.name());
            if (p.direction() == Direction.IN) {
                if (a.choice() != Choice.DEFAULT) {
                    args.add(name + " => " + value(p, a));
                }
                continue;
            }
            String variable = "v" + i;
            declare.append("  ").append(variable).append(' ').append(declared(p.type()));
            if (p.direction() == Direction.INOUT && a.choice() != Choice.DEFAULT) {
                declare.append(" := ").append(value(p, a));
            }
            declare.append(";\n");
            args.add(name + " => " + variable);
            outs.add(out(p.name(), p.type()));
            variables.add(variable);
        }
        String target = plugin.quoteIdentifier(r.schema()) + "."
                + (r.pack() == null ? "" : plugin.quoteIdentifier(r.pack()) + ".") + plugin.quoteIdentifier(r.name())
                + (args.isEmpty() ? "" : "(" + String.join(", ", args) + ")");
        if (r.function() && r.returnType() != null) {
            declare.append("  deer_return ").append(declared(r.returnType())).append(";\n");
            target = "deer_return := " + target;
            outs.addFirst(out("return", r.returnType()));
            variables.addFirst("deer_return");
        }
        String head = (declare.isEmpty() ? "" : "DECLARE\n" + declare) + "BEGIN\n  " + target + ";\n";
        StringBuilder call = new StringBuilder(head);
        StringBuilder script = new StringBuilder(head);
        for (int i = 0; i < outs.size(); i++) {
            call.append("  ? := ").append(variables.get(i)).append(";\n");
            script.append("  ").append(outs.get(i).cursor() ? "DBMS_SQL.RETURN_RESULT(" : "DBMS_OUTPUT.PUT_LINE(")
                    .append(variables.get(i)).append(");\n");
        }
        return new Call(List.of(), call.append("END;").toString(), outs, null,
                script.append("END;\n/").toString(), null);
    }
}
