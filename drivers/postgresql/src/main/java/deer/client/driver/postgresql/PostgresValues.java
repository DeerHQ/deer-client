package deer.client.driver.postgresql;

import deer.client.db.debug.DebugSession.Variable;
import java.util.ArrayList;
import java.util.List;

/** Scompone il testo che il server dà a record, {@code (1,"a b",)}, e vettori, {@code {1,NULL}}. */
final class PostgresValues {
    /** Oltre, un vettore non si elenca tutto: la finestra deve restare usabile. */
    private static final int MAX = 500;

    private PostgresValues() {}

    static List<Variable> fields(List<String[]> fields, String value, boolean argument) {
        List<String> parts = split(value, '(', ')', false);
        List<Variable> out = new ArrayList<>();
        for (int i = 0; i < parts.size() && i < MAX; i++) {
            // Di un record anonimo, o che non combacia col tipo, i nomi non si sanno.
            boolean named = fields.size() == parts.size();
            out.add(new Variable(named ? fields.get(i)[0] : "f" + (i + 1), named ? fields.get(i)[1] : "",
                    parts.get(i), argument));
        }
        return out;
    }

    static List<Variable> elements(String type, String value, boolean argument) {
        int first = 1;
        String body = value;
        // Con limiti diversi da 1 il server li scrive davanti: [0:1]={a,b}
        if (body.startsWith("[")) {
            int colon = body.indexOf(':');
            int open = body.indexOf('{');
            if (colon < 0 || open < 0) {
                return List.of();
            }
            first = Integer.parseInt(body.substring(1, colon));
            body = body.substring(open);
        }
        String element = type.substring(0, type.length() - 2);
        List<String> parts = split(body, '{', '}', true);
        List<Variable> out = new ArrayList<>();
        for (int i = 0; i < parts.size() && i < MAX; i++) {
            String part = parts.get(i);
            boolean nested = part != null && part.startsWith("{") && !element.startsWith("json");
            out.add(new Variable("[" + (first + i) + "]", nested ? type : element, part, argument));
        }
        return out;
    }

    /**
     * Le parti di primo livello. In un vettore {@code NULL} senza apici è nullo e le graffe annidate restano intere;
     * in un record è nullo il campo vuoto.
     */
    private static List<String> split(String value, char open, char close, boolean array) {
        List<String> out = new ArrayList<>();
        if (value.length() < 2 || value.charAt(0) != open || value.charAt(value.length() - 1) != close
                || array && value.length() == 2) {
            return out;
        }
        StringBuilder part = new StringBuilder();
        boolean quoted = false;
        boolean wasQuoted = false;
        int depth = 0;
        for (int i = 1; i < value.length() - 1; i++) {
            char c = value.charAt(i);
            boolean keep = depth > 0;
            if (c == '\\' && i + 1 < value.length() - 1) {
                if (keep) {
                    part.append(c);
                }
                part.append(value.charAt(++i));
            } else if (c == '"') {
                if (quoted && !keep && i + 1 < value.length() - 1 && value.charAt(i + 1) == '"') {
                    part.append(value.charAt(++i));
                    continue;
                }
                quoted = !quoted;
                wasQuoted = true;
                if (keep) {
                    part.append(c);
                }
            } else if (!quoted && array && c == '{') {
                depth++;
                part.append(c);
            } else if (!quoted && array && c == '}') {
                depth--;
                part.append(c);
            } else if (!quoted && depth == 0 && c == ',') {
                out.add(done(part, wasQuoted, array));
                part.setLength(0);
                wasQuoted = false;
            } else {
                part.append(c);
            }
        }
        out.add(done(part, wasQuoted, array));
        return out;
    }

    private static String done(StringBuilder part, boolean quoted, boolean array) {
        String text = part.toString();
        return !quoted && (array ? text.equals("NULL") : text.isEmpty()) ? null : text;
    }
}
