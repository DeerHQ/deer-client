package deer.client.analysis.monitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Confronti ed esportazioni di elenchi di testo. */
public final class Tables {
    /** Una differenza fra due server; il valore che manca è {@code null}. */
    public record Difference(String key, String left, String right) {}

    private Tables() {}

    /** Chiave e valore dalle prime due colonne. */
    public static Map<String, String> keyed(List<List<String>> rows) {
        Map<String, String> out = new LinkedHashMap<>();
        for (List<String> row : rows) {
            out.put(Objects.toString(row.get(0), ""), row.size() > 1 ? Objects.toString(row.get(1), "") : "");
        }
        return out;
    }

    public static List<Difference> compare(Map<String, String> left, Map<String, String> right) {
        Set<String> keys = new LinkedHashSet<>(left.keySet());
        keys.addAll(right.keySet());
        List<Difference> out = new ArrayList<>();
        for (String k : keys) {
            if (!Objects.equals(left.get(k), right.get(k))) {
                out.add(new Difference(k, left.get(k), right.get(k)));
            }
        }
        return out;
    }

    /** Un documento HTML autonomo, stampabile dal browser. */
    public static String html(String title, List<String> columns, List<List<String>> rows) {
        StringBuilder out = new StringBuilder("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>")
                .append(escape(title)).append("</title><style>body{font-family:sans-serif}"
                        + "table{border-collapse:collapse}td,th{border:1px solid;padding:4px 8px;text-align:left}"
                        + "</style></head><body><h1>").append(escape(title)).append("</h1><table><tr>");
        columns.forEach(c -> out.append("<th>").append(escape(c)).append("</th>"));
        out.append("</tr>\n");
        for (List<String> row : rows) {
            out.append("<tr>");
            row.forEach(v -> out.append("<td>").append(escape(v)).append("</td>"));
            out.append("</tr>\n");
        }
        return out.append("</table></body></html>\n").toString();
    }

    public static String csv(List<String> columns, List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        line(out, columns);
        rows.forEach(r -> line(out, r));
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            String v = Objects.toString(values.get(i), "");
            // Un foglio di calcolo eseguirebbe come formula ciò che comincia così.
            if (!v.isEmpty() && "=+@".indexOf(v.charAt(0)) >= 0) {
                v = "'" + v;
            }
            out.append(i == 0 ? "" : ",").append('"').append(v.replace("\"", "\"\"")).append('"');
        }
        out.append('\n');
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
