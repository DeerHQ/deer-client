package deer.client.app.report;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Le righe di una parte del report: raggruppate, con subtotali e totale, colori e dati del grafico. */
public final class ReportData {
    private ReportData() {}

    /** Che cos'è una riga; {@code BREAK} apre una pagina nuova. */
    public enum Kind {
        DATA, SUBTOTAL, TOTAL, BREAK
    }

    /** Una riga: celle e, per ogni cella, il colore di sfondo o {@code null}. */
    public record Row(Kind kind, List<String> cells, List<String> colors) {}

    /** I punti del grafico: le somme del valore per etichetta. */
    public record Series(String type, String title, Map<String, BigDecimal> points) {}

    /** Una parte: titolo, colonne, righe, grafico (o {@code null}). */
    public record Part(String title, List<String> columns, List<Row> rows, Series chart, boolean newPage) {}

    static Part part(String title, List<String> columns, List<List<String>> rows, List<String> groups,
            List<String> totals, String totalWord, List<ReportDefinition.Highlight> highlights,
            ReportDefinition.Chart chart, boolean newPage, boolean breakByGroup) {
        List<Integer> by = groups.stream().map(columns::indexOf).filter(i -> i >= 0).toList();
        List<Integer> sums = totals.stream().map(columns::indexOf).filter(i -> i >= 0).toList();
        List<List<String>> sorted = new ArrayList<>(rows);
        Comparator<List<String>> order = (a, b) -> 0;
        for (int column : by) {
            order = order.thenComparing(r -> String.valueOf(r.get(column)));
        }
        sorted.sort(order);
        List<Row> out = new ArrayList<>();
        add(out, sorted, by, sums, 0, columns, totalWord, highlights, breakByGroup);
        if (!sums.isEmpty()) {
            out.add(total(sorted, sums, columns.size(), 0, totalWord, Kind.TOTAL));
        }
        return new Part(title, columns, out, series(chart, columns, sorted), newPage);
    }

    private static void add(List<Row> out, List<List<String>> rows, List<Integer> by, List<Integer> sums, int level,
            List<String> columns, String totalWord, List<ReportDefinition.Highlight> highlights,
            boolean breakByGroup) {
        if (level >= by.size()) {
            for (List<String> row : rows) {
                out.add(new Row(Kind.DATA, row, colors(columns, row, highlights)));
            }
            return;
        }
        int column = by.get(level);
        int from = 0;
        for (int i = 1; i <= rows.size(); i++) {
            if (i == rows.size()
                    || !String.valueOf(rows.get(i).get(column)).equals(String.valueOf(rows.get(from).get(column)))) {
                if (breakByGroup && level == 0 && from > 0) {
                    out.add(new Row(Kind.BREAK, List.of(), List.of()));
                }
                List<List<String>> group = rows.subList(from, i);
                add(out, group, by, sums, level + 1, columns, totalWord, highlights, breakByGroup);
                if (!sums.isEmpty()) {
                    out.add(total(group, sums, columns.size(), column,
                            totalWord + " " + group.getFirst().get(column), Kind.SUBTOTAL));
                }
                from = i;
            }
        }
    }

    private static List<String> colors(List<String> columns, List<String> row,
            List<ReportDefinition.Highlight> highlights) {
        List<String> colors = new ArrayList<>(java.util.Collections.nCopies(columns.size(), null));
        for (ReportDefinition.Highlight h : highlights) {
            int at = columns.indexOf(h.column());
            if (at >= 0 && colors.get(at) == null && h.matches(row.get(at))) {
                colors.set(at, h.color());
            }
        }
        return colors;
    }

    private static BigDecimal number(String cell) {
        try {
            return cell == null ? null : new BigDecimal(cell.strip());
        } catch (NumberFormatException e) {
            // Un valore non numerico, per esempio mascherato, non si somma.
            return null;
        }
    }

    private static Row total(List<List<String>> rows, List<Integer> sums, int width, int labelAt, String label,
            Kind kind) {
        List<String> line = new ArrayList<>(java.util.Collections.nCopies(width, ""));
        line.set(labelAt, label);
        for (int column : sums) {
            BigDecimal sum = BigDecimal.ZERO;
            for (List<String> row : rows) {
                BigDecimal n = number(row.get(column));
                sum = n == null ? sum : sum.add(n);
            }
            line.set(column, sum.toPlainString());
        }
        return new Row(kind, line, java.util.Collections.nCopies(width, null));
    }

    static Series series(ReportDefinition.Chart chart, List<String> columns, List<List<String>> rows) {
        if (chart == null) {
            return null;
        }
        int label = columns.indexOf(chart.label());
        int value = columns.indexOf(chart.value());
        if (label < 0 || value < 0) {
            return null;
        }
        Map<String, BigDecimal> points = new LinkedHashMap<>();
        for (List<String> row : rows) {
            BigDecimal n = number(row.get(value));
            if (n != null && (points.size() < 50 || points.containsKey(String.valueOf(row.get(label))))) {
                points.merge(String.valueOf(row.get(label)), n, BigDecimal::add);
            }
        }
        return points.isEmpty() ? null : new Series(chart.type(), chart.value(), points);
    }
}
