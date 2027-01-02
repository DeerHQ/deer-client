package deer.client.app.report;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Le righe di un report: raggruppate, con subtotali e totale. */
final class ReportLayout {
    private ReportLayout() {}

    static List<List<String>> rows(List<String> columns, List<List<String>> rows, List<String> groups,
            List<String> totals, String totalWord) {
        List<Integer> by = groups.stream().map(columns::indexOf).filter(i -> i >= 0).toList();
        List<Integer> sums = totals.stream().map(columns::indexOf).filter(i -> i >= 0).toList();
        List<List<String>> sorted = new ArrayList<>(rows);
        Comparator<List<String>> order = (a, b) -> 0;
        for (int column : by) {
            order = order.thenComparing(r -> String.valueOf(r.get(column)));
        }
        sorted.sort(order);
        List<List<String>> out = new ArrayList<>();
        add(out, sorted, by, sums, 0, columns.size(), totalWord);
        if (!sums.isEmpty()) {
            out.add(total(sorted, sums, columns.size(), 0, totalWord));
        }
        return out;
    }

    private static void add(List<List<String>> out, List<List<String>> rows, List<Integer> by, List<Integer> sums,
            int level, int width, String totalWord) {
        if (level >= by.size()) {
            out.addAll(rows);
            return;
        }
        int column = by.get(level);
        int from = 0;
        for (int i = 1; i <= rows.size(); i++) {
            if (i == rows.size()
                    || !String.valueOf(rows.get(i).get(column)).equals(String.valueOf(rows.get(from).get(column)))) {
                List<List<String>> group = rows.subList(from, i);
                add(out, group, by, sums, level + 1, width, totalWord);
                if (!sums.isEmpty()) {
                    out.add(total(group, sums, width, column, totalWord + " " + group.getFirst().get(column)));
                }
                from = i;
            }
        }
    }

    private static List<String> total(List<List<String>> rows, List<Integer> sums, int width, int labelAt,
            String label) {
        List<String> line = new ArrayList<>(java.util.Collections.nCopies(width, ""));
        line.set(labelAt, label);
        for (int column : sums) {
            BigDecimal sum = BigDecimal.ZERO;
            for (List<String> row : rows) {
                try {
                    sum = row.get(column) == null ? sum : sum.add(new BigDecimal(row.get(column).strip()));
                } catch (NumberFormatException e) {
                    // Un valore non numerico, per esempio mascherato, non si somma.
                }
            }
            line.set(column, sum.toPlainString());
        }
        return line;
    }

    static String html(String title, List<String> columns, List<List<String>> rows) {
        StringBuilder out = new StringBuilder("<!doctype html><meta charset=\"utf-8\"><title>").append(escape(title))
                .append("</title><style>table{border-collapse:collapse}td,th{border:1px solid #888;padding:2px 6px}"
                        + "</style><h1>").append(escape(title)).append("</h1><table><thead><tr>");
        columns.forEach(c -> out.append("<th>").append(escape(c)));
        out.append("</thead><tbody>");
        for (List<String> row : rows) {
            out.append("<tr>");
            row.forEach(v -> out.append("<td>").append(escape(v)));
        }
        return out.append("</tbody></table>").toString();
    }

    private static String escape(String s) {
        return s == null ? "NULL" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
