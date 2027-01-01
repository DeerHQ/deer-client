package deer.client.sqltools.review;

import java.util.List;
import java.util.function.Function;

/** Il rapporto in HTML: le stesse segnalazioni e metriche dell'applicazione, senza risorse esterne. */
public final class HtmlReport {
    private HtmlReport() {}

    /**
     * @param text il testo di una chiave, nella lingua scelta
     * @param name il nome leggibile della regola di una segnalazione
     * @param why il rischio di una segnalazione
     */
    public static String of(CodeReport report, Function<String, String> text,
            Function<CodeReport.Finding, String> name, Function<CodeReport.Finding, String> why) {
        StringBuilder h = new StringBuilder("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>")
                .append(esc(text.apply("review.title"))).append("</title><style>body{font-family:sans-serif}")
                .append("table{border-collapse:collapse}td,th{border:1px solid #999;padding:3px 8px;")
                .append("text-align:left;vertical-align:top}</style></head><body><h1>")
                .append(esc(text.apply("review.title"))).append("</h1>");
        findings(h, report.findings(), text, name, why, "review.findings", false);
        findings(h, report.ignored(), text, name, why, "review.ignored", true);
        table(h, text, "review.metrics", List.of("review.object", "review.unit", "review.line", "review.lines",
                "review.complexity", "review.depth"));
        for (CodeReport.Metric m : report.metrics()) {
            row(h, m.source(), m.unit(), m.line(), m.lines(), m.complexity(), m.depth());
        }
        h.append("</table>");
        table(h, text, "review.unread", List.of("review.object", "review.unit", "review.line", "review.reason"));
        for (CodeReport.Unread u : report.unread()) {
            String key = "review.unread." + u.reason();
            String known = List.of("unterminated", "mismatched", "unsupported").contains(u.reason())
                    ? text.apply(key) : u.reason();
            row(h, u.source(), u.unit(), u.line(), known);
        }
        return h.append("</table></body></html>\n").toString();
    }

    private static void findings(StringBuilder h, List<CodeReport.Finding> list, Function<String, String> text,
            Function<CodeReport.Finding, String> name, Function<CodeReport.Finding, String> why, String title,
            boolean ignored) {
        table(h, text, title, List.of("review.severity", "review.rule", "review.object", "review.unit",
                "review.line", "review.code", ignored ? "review.reason" : "review.why"));
        for (CodeReport.Finding f : list) {
            String severity = "review.severity." + f.severity().name();
            row(h, text.apply(severity), name.apply(f), f.source(), f.unit(), f.line(), f.code(),
                    ignored ? f.reason() : why.apply(f));
        }
        h.append("</table>");
    }

    private static void table(StringBuilder h, Function<String, String> text, String title, List<String> columns) {
        h.append("<h2>").append(esc(text.apply(title))).append("</h2><table><tr>");
        columns.forEach(c -> h.append("<th>").append(esc(text.apply(c))).append("</th>"));
        h.append("</tr>");
    }

    private static void row(StringBuilder h, Object... cells) {
        h.append("<tr>");
        for (Object c : cells) {
            h.append("<td>").append(esc(String.valueOf(c))).append("</td>");
        }
        h.append("</tr>\n");
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
