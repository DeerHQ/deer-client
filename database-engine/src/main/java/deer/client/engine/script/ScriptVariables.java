package deer.client.engine.script;

import deer.client.engine.ScriptBinds;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Le variabili di {@code VARIABLE}: si leggono e si scrivono con {@code :nome}, si mostrano con {@code PRINT}. */
final class ScriptVariables {
    private static final int MAX_ROWS = 10_000;

    /** Un cursore già letto. */
    record Cursor(List<String> columns, List<List<Object>> rows) {}

    static final class Variable {
        final String name;
        private final String type;
        private final int jdbcType;
        Object value;

        private Variable(String name, String type, int jdbcType) {
            this.name = name;
            this.type = type;
            this.jdbcType = jdbcType;
        }
    }

    private final Map<String, Variable> variables = new LinkedHashMap<>();

    /** Il tipo PL/SQL e quello JDBC di un tipo di {@code VARIABLE}; vuoto se non si sa legare. */
    static Optional<Map.Entry<String, Integer>> type(String written) {
        String t = written.strip().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
        if (t.matches("NUMBER|BINARY_FLOAT|BINARY_DOUBLE")) {
            return Optional.of(Map.entry(t, Types.NUMERIC));
        }
        if (t.matches("N?(VARCHAR2|CHAR)(\\(\\d+(CHAR|BYTE)?\\))?")) {
            String sized = t.contains("(") ? t.replaceAll("(CHAR|BYTE)\\)", " $1)")
                    : t + (t.endsWith("2") ? "(4000)" : "(1)");
            return Optional.of(Map.entry(sized, Types.VARCHAR));
        }
        if (t.matches("N?CLOB")) {
            return Optional.of(Map.entry(t, Types.CLOB));
        }
        return t.equals("REFCURSOR") ? Optional.of(Map.entry("SYS_REFCURSOR", Types.REF_CURSOR)) : Optional.empty();
    }

    void declare(String name, String written, String initial) {
        var type = type(written).orElseThrow();
        Variable v = new Variable(name.toUpperCase(Locale.ROOT), type.getKey(), type.getValue());
        v.value = initial.isEmpty() ? null : initial;
        variables.put(v.name, v);
    }

    Optional<Variable> get(String name) {
        return Optional.ofNullable(variables.get(name.toUpperCase(Locale.ROOT)));
    }

    List<Variable> all() {
        return List.copyOf(variables.values());
    }

    /**
     * I parametri dell'istruzione, se nomina variabili dichiarate. Un blocco PL/SQL si racchiude in un altro con
     * una variabile locale per nome: così ripetizioni di {@code :nome} restano la stessa variabile.
     */
    Optional<ScriptBinds> binds(String sql) {
        if (variables.isEmpty()) {
            return Optional.empty();
        }
        List<Token> tokens = new SqlLexer(SqlFlavor.ORACLE).tokenize(sql);
        String first = tokens.stream().filter(Token::significant).findFirst()
                .map(t -> t.text().toUpperCase(Locale.ROOT)).orElse("");
        boolean block = first.equals("BEGIN") || first.equals("DECLARE");
        if (!block && !first.matches("SELECT|WITH|INSERT|UPDATE|DELETE|MERGE")) {
            return Optional.empty();
        }
        List<Variable> used = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Token t : tokens) {
            Variable v = t.type() == TokenType.PARAMETER && t.text().startsWith(":")
                    ? variables.get(t.text().substring(1).toUpperCase(Locale.ROOT)) : null;
            if (v == null) {
                text.append(t.text());
            } else if (block) {
                if (!used.contains(v)) {
                    used.add(v);
                }
                text.append("deer_").append(v.name);
            } else {
                used.add(v);
                text.append('?');
            }
        }
        if (used.isEmpty()) {
            return Optional.empty();
        }
        if (!block) {
            return Optional.of(bound(text.toString(), used, List.of()));
        }
        StringBuilder wrapped = new StringBuilder("DECLARE\n");
        List<Variable> inputs = new ArrayList<>();
        for (Variable v : used) {
            wrapped.append("  deer_").append(v.name).append(' ').append(v.type);
            if (v.jdbcType != Types.REF_CURSOR) {
                wrapped.append(" := ?");
                inputs.add(v);
            }
            wrapped.append(";\n");
        }
        String inner = text.toString().strip();
        wrapped.append("BEGIN\n").append(inner).append(inner.endsWith(";") ? "\n" : ";\n");
        used.forEach(v -> wrapped.append("  ? := deer_").append(v.name).append(";\n"));
        return Optional.of(bound(wrapped.append("END;").toString(), inputs, used));
    }

    private static ScriptBinds bound(String sql, List<Variable> inputs, List<Variable> outputs) {
        return new ScriptBinds() {
            @Override
            public String sql() {
                return sql;
            }

            @Override
            public void set(CallableStatement st) throws SQLException {
                int at = 1;
                for (Variable v : inputs) {
                    if (v.value == null) {
                        st.setNull(at++, v.jdbcType);
                    } else {
                        st.setString(at++, v.value.toString());
                    }
                }
                for (Variable v : outputs) {
                    st.registerOutParameter(at++, v.jdbcType);
                }
            }

            @Override
            public void read(CallableStatement st) throws SQLException {
                int at = inputs.size() + 1;
                for (Variable v : outputs) {
                    if (v.jdbcType == Types.REF_CURSOR) {
                        try (ResultSet rs = (ResultSet) st.getObject(at++)) {
                            v.value = rs == null ? null : cursor(rs);
                        }
                    } else {
                        v.value = st.getString(at++);
                    }
                }
            }
        };
    }

    private static Cursor cursor(ResultSet rs) throws SQLException {
        var meta = rs.getMetaData();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            columns.add(meta.getColumnLabel(i));
        }
        List<List<Object>> rows = new ArrayList<>();
        while (rows.size() < MAX_ROWS && rs.next()) {
            List<Object> row = new ArrayList<>();
            for (int i = 1; i <= columns.size(); i++) {
                Object value = rs.getObject(i);
                row.add(value);
            }
            rows.add(row);
        }
        return new Cursor(columns, rows);
    }
}
