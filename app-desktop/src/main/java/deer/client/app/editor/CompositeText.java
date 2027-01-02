package deer.client.app.editor;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Oggetti, collezioni e cursori letti dal testo della cella: il JSON composto dal plugin, o il letterale del
 * motore ({@code {1,2}}, {@code [{'a': 1}]}). Serve al riassunto in cella, alla griglia e all'appiattimento.
 */
final class CompositeText {
    /** Il tipo «cursore» di Oracle, fuori da {@link Types}. */
    private static final int ORACLE_CURSOR = -10;
    private static final int SUMMARY = 80;

    private final String text;
    private int at;

    private CompositeText(String text) {
        this.text = text;
    }

    static boolean composite(ColumnInfo c) {
        String type = c.typeName() == null ? "" : c.typeName();
        return switch (c.jdbcType()) {
            case Types.STRUCT, Types.ARRAY, Types.REF_CURSOR, ORACLE_CURSOR -> true;
            default -> type.endsWith("[]") || type.startsWith("Array(") || type.startsWith("Map(")
                    || type.startsWith("Tuple(") || type.startsWith("STRUCT(") || type.startsWith("MAP(");
        };
    }

    /** Vero se la cella non si modifica: oggetti, cursori e collezioni di Oracle (il tipo è «SCHEMA.NOME»). */
    static boolean readOnly(ColumnInfo c) {
        int t = c.jdbcType();
        return t == Types.STRUCT || t == Types.REF_CURSOR || t == ORACLE_CURSOR
                || t == Types.ARRAY && c.typeName() != null && c.typeName().matches("[^(\\[ ]+\\.[^(\\[ ]+");
    }

    /** La struttura del testo: una mappa o una lista; vuoto se non è un valore composto leggibile. */
    static Optional<Object> parse(String text) {
        if (text == null || text.isEmpty() || "{[(".indexOf(text.charAt(0)) < 0) {
            return Optional.empty();
        }
        CompositeText p = new CompositeText(text);
        try {
            Object value = p.value(0);
            p.spaces();
            return p.at == text.length() ? Optional.of(value) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Object value(int depth) {
        spaces();
        if (at >= text.length() || depth > 20) {
            throw new IllegalArgumentException();
        }
        return switch (text.charAt(at)) {
            case '[' -> list(']', depth);
            case '(' -> list(')', depth);
            case '{' -> braces(depth);
            case '"', '\'' -> quoted();
            default -> bare("");
        };
    }

    private List<Object> list(char end, int depth) {
        List<Object> out = new ArrayList<>();
        at++;
        spaces();
        if (next(end)) {
            return out;
        }
        do {
            out.add(value(depth + 1));
            spaces();
        } while (next(','));
        expect(end);
        return out;
    }

    /** Graffe: una mappa se dopo il primo elemento c'è «=», o «:» dopo una chiave tra virgolette; se no una lista. */
    private Object braces(int depth) {
        at++;
        spaces();
        if (next('}')) {
            return new LinkedHashMap<String, Object>();
        }
        boolean quotedKey = at < text.length() && (text.charAt(at) == '"' || text.charAt(at) == '\'');
        int from = at;
        Object first = quotedKey ? quoted() : at < text.length() && "[{(".indexOf(text.charAt(at)) >= 0
                ? value(depth + 1) : bare("=");
        spaces();
        if (quotedKey && next(':') || next('=')) {
            Map<String, Object> map = new LinkedHashMap<>();
            Object key = first;
            while (true) {
                map.put(String.valueOf(key), value(depth + 1));
                spaces();
                if (!next(',')) {
                    break;
                }
                spaces();
                key = at < text.length() && (text.charAt(at) == '"' || text.charAt(at) == '\'') ? quoted() : bare("=:");
                spaces();
                if (!next(':')) {
                    expect('=');
                }
            }
            expect('}');
            return map;
        }
        at = from;
        at--;
        return list('}', depth);
    }

    private String quoted() {
        char quote = text.charAt(at++);
        StringBuilder out = new StringBuilder();
        while (at < text.length()) {
            char c = text.charAt(at++);
            if (c == '\\' && at < text.length()) {
                char e = text.charAt(at++);
                if (e == 'u' && at + 4 <= text.length()) {
                    out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                    at += 4;
                } else {
                    out.append(e == 'n' ? '\n' : e == 'r' ? '\r' : e == 't' ? '\t' : e);
                }
            } else if (c == quote) {
                if (!next(quote)) {
                    return out.toString();
                }
                out.append(quote);
            } else {
                out.append(c);
            }
        }
        throw new IllegalArgumentException();
    }

    private String bare(String stop) {
        int from = at;
        while (at < text.length() && ",}])".indexOf(text.charAt(at)) < 0 && stop.indexOf(text.charAt(at)) < 0) {
            at++;
        }
        String out = text.substring(from, at).strip();
        if (out.isEmpty()) {
            throw new IllegalArgumentException();
        }
        return out.equalsIgnoreCase("null") ? null : out;
    }

    private void spaces() {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
    }

    private boolean next(char c) {
        if (at < text.length() && text.charAt(at) == c) {
            at++;
            return true;
        }
        return false;
    }

    private void expect(char c) {
        if (!next(c)) {
            throw new IllegalArgumentException();
        }
    }

    /** Tipo, numero di elementi e primi valori, tagliato a misura di cella. */
    static String summary(Object value) {
        String s = switch (value) {
            case null -> "NULL";
            case List<?> list -> "[" + list.size() + "] " + join(list.stream().limit(5).map(CompositeText::brief)
                    .toList());
            case Map<?, ?> map -> {
                Object type = map.get("@tipo");
                String body = join(map.entrySet().stream().filter(e -> !String.valueOf(e.getKey()).startsWith("@"))
                        .limit(5).map(e -> e.getKey() + "=" + brief(e.getValue())).toList());
                yield map.containsKey("@errore") ? String.valueOf(map.get("@errore"))
                        : type == null ? "{" + body + "}" : type + "(" + body + ")";
            }
            default -> value.toString();
        };
        return s.length() > SUMMARY ? s.substring(0, SUMMARY) + "…" : s;
    }

    private static String join(List<String> parts) {
        StringJoiner j = new StringJoiner(", ");
        parts.forEach(j::add);
        return j.toString();
    }

    private static String brief(Object v) {
        return switch (v) {
            case null -> "NULL";
            case List<?> list -> "[" + list.size() + "]";
            case Map<?, ?> map -> map.containsKey("@tagliato") ? "…" : "{…}";
            default -> v.toString();
        };
    }

    /** Una tabella: le colonne e, per ogni riga, il valore di ogni colonna (assente se manca). */
    record Table(List<String> columns, List<Map<String, Object>> rows) {}

    /** Gli elementi come righe; gli attributi annidati diventano colonne «a.b». Le liste restano intere. */
    static Table table(List<?> items) {
        Set<String> columns = new LinkedHashSet<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            flatten("", item, row);
            columns.addAll(row.keySet());
            rows.add(row);
        }
        return new Table(List.copyOf(columns), rows);
    }

    private static void flatten(String prefix, Object value, Map<String, Object> out) {
        if (value instanceof Map<?, ?> map && !map.isEmpty()) {
            map.forEach((k, v) -> {
                if (!"@tipo".equals(k)) {
                    flatten(prefix.isEmpty() ? String.valueOf(k) : prefix + "." + k, v, out);
                }
            });
        } else {
            out.put(prefix.isEmpty() ? "value" : prefix, value);
        }
    }

    /** Il testo di una cella della tabella. */
    static String cell(Object value) {
        return value == null ? "NULL" : value instanceof List || value instanceof Map ? summary(value)
                : value.toString();
    }

    /** La tabella come testo separato, con le virgolette dove servono. */
    static String delimited(Table table, char separator) {
        StringBuilder out = new StringBuilder();
        line(out, table.columns(), separator);
        for (Map<String, Object> row : table.rows()) {
            line(out, table.columns().stream().map(c -> row.get(c) == null ? "" : cell(row.get(c))).toList(),
                    separator);
        }
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> cells, char separator) {
        for (int i = 0; i < cells.size(); i++) {
            String c = cells.get(i);
            if (i > 0) {
                out.append(separator);
            }
            if (c.indexOf(separator) >= 0 || c.indexOf('"') >= 0 || c.indexOf('\n') >= 0 || c.indexOf('\r') >= 0) {
                out.append('"').append(c.replace("\"", "\"\"")).append('"');
            } else {
                out.append(c);
            }
        }
        out.append('\n');
    }
}
