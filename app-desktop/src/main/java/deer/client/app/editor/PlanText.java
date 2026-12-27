package deer.client.app.editor;

import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Il piano di esecuzione come testo. PostgreSQL e Oracle danno già righe di
 * testo indentate; SQLite dà un albero ({@code id}, {@code parent},
 * {@code detail}) che qui diventa indentato; ogni altro risultato diventa una
 * tabella separata da tabulazioni.
 */
final class PlanText {
    private PlanText() {}

    static String render(ExecutionResult.Rows rows) {
        List<ColumnInfo> cols = rows.columns();
        int id = index(cols, "id");
        int parent = index(cols, "parent");
        int detail = index(cols, "detail");
        if (id >= 0 && parent >= 0 && detail >= 0) {
            return tree(rows.rows(), id, parent, detail);
        }
        StringBuilder sb = new StringBuilder();
        if (cols.size() == 1) {
            for (List<Object> r : rows.rows()) {
                sb.append(r.getFirst() == null ? "" : r.getFirst().toString()).append('\n');
            }
            return sb.toString();
        }
        for (int i = 0; i < cols.size(); i++) {
            sb.append(i > 0 ? "\t" : "").append(cols.get(i).label());
        }
        sb.append('\n');
        for (List<Object> r : rows.rows()) {
            for (int i = 0; i < r.size(); i++) {
                sb.append(i > 0 ? "\t" : "").append(r.get(i) == null ? "" : r.get(i).toString());
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    static String tree(List<List<Object>> rows, int id, int parent, int detail) {
        Map<String, Integer> depth = new HashMap<>();
        List<String> lines = new ArrayList<>();
        for (List<Object> r : rows) {
            String self = String.valueOf(r.get(id));
            String up = String.valueOf(r.get(parent));
            int d = depth.containsKey(up) ? depth.get(up) + 1 : 0;
            depth.put(self, d);
            lines.add("  ".repeat(d) + (d > 0 ? "└─ " : "") + r.get(detail));
        }
        return String.join("\n", lines) + "\n";
    }

    private static int index(List<ColumnInfo> cols, String name) {
        for (int i = 0; i < cols.size(); i++) {
            if (cols.get(i).label().toLowerCase(Locale.ROOT).equals(name)) {
                return i;
            }
        }
        return -1;
    }
}
