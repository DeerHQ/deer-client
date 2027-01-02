package deer.client.sqltools;

import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I valori delle variabili come parametri invece che nel testo, per le colonne
 * che il driver cifra. Un'espressione, che non è un valore, resta nel testo.
 *
 * @param sql il testo con un {@code ?} per valore
 * @param values i valori come testo, {@code null} per NULL
 */
public record ProtectedParameters(String sql, List<String> values) {
    private static final Pattern STRING = Pattern.compile("(?s)[Nn]?'((?:[^']|'')*)'");
    private static final Pattern NUMBER = Pattern.compile("\\(?([+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?)\\)?");
    private static final Pattern BINARY = Pattern.compile("0x[0-9A-Fa-f]*");

    public static ProtectedParameters of(String sql, SqlFlavor flavor, Map<String, ParamValue> values) {
        StringBuilder out = new StringBuilder();
        List<String> bound = new ArrayList<>();
        int at = 0;
        for (var p : SqlParameters.find(sql, flavor)) {
            ParamValue value = values.get(p.name());
            if (value == null) {
                continue;
            }
            String literal = SqlParameters.literal(value, flavor).strip();
            out.append(sql, at, p.start());
            at = p.end();
            Matcher string = STRING.matcher(literal);
            Matcher number = NUMBER.matcher(literal);
            if (string.matches()) {
                bound.add(string.group(1).replace("''", "'"));
            } else if (number.matches()) {
                bound.add(number.group(1));
            } else if (BINARY.matcher(literal).matches()) {
                bound.add(literal);
            } else if (literal.equalsIgnoreCase("NULL")) {
                bound.add(null);
            } else {
                out.append(literal);
                continue;
            }
            out.append('?');
        }
        out.append(sql.substring(at));
        return new ProtectedParameters(out.toString(), java.util.Collections.unmodifiableList(bound));
    }
}
