package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.ItemDifference;
import deer.client.app.features.SchemaComparison.TableDifference;
import deer.client.engine.DataCompare;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * I rapporti HTML dei confronti, senza interfaccia: quello degli schemi
 * (riepilogo, tabelle con le differenze, script di migrazione) e quello dei
 * dati (conteggi e righe diverse con le celle cambiate evidenziate). Sono
 * file unici, con lo stile dentro, da aprire in un browser o allegare.
 */
public final class CompareReports {
    private CompareReports() {}

    private static final String CSS = """
            body { font-family: -apple-system, "Segoe UI", "Helvetica Neue", Arial, sans-serif; margin: 2em auto;
                max-width: 1200px; padding: 0 1em; color: #1f2328; line-height: 1.4; }
            .sub { color: #6e7781; margin-top: 0; }
            table { border-collapse: collapse; font-size: 13px; margin: .5em 0 1.5em; }
            th, td { border: 1px solid #d0d7de; padding: 3px 8px; text-align: left; vertical-align: top; }
            th { background: #f6f8fa; }
            .added { background: #dafbe1; } .removed { background: #ffebe9; } .changed { background: #fff8c5; }
            .cell-changed { background: #fff8c5; font-weight: bold; }
            .null { color: #8c959f; font-style: italic; }
            .summary td { text-align: right; } .summary td:first-child { text-align: left; }
            pre { background: #f6f8fa; padding: 10px; overflow: auto; border-radius: 6px; font-size: 12px; }
            code { font-family: ui-monospace, Menlo, Consolas, monospace; }
            """;

    /**
     * Il rapporto del confronto di schemi.
     *
     * @param source il nome della sorgente (connessione e schema)
     * @param target il nome della destinazione
     * @param result l'esito
     * @param script lo script di migrazione mostrato, anche vuoto
     */
    public static String schemaHtml(String source, String target, SchemaComparison.Result result, String script) {
        return schemaHtml(source, target, result, script, List.of());
    }

    /** Come sopra, con le righe su viste, routine e altri oggetti. */
    public static String schemaHtml(String source, String target, SchemaComparison.Result result, String script,
            List<String> objects) {
        StringBuilder sb = start(I18n.t("report.schema.title"));
        sb.append("<p class=\"sub\">").append(esc(I18n.t("report.schema.sides", source, target))).append("<br>")
                .append(esc(I18n.t("report.generated", now()))).append("</p>\n");
        sb.append("<table class=\"summary\"><tbody>\n");
        summaryRow(sb, I18n.t("report.schema.added"), result.count(Change.ADDED), "added");
        summaryRow(sb, I18n.t("report.schema.removed"), result.count(Change.REMOVED), "removed");
        summaryRow(sb, I18n.t("report.schema.changed"), result.count(Change.CHANGED), "changed");
        summaryRow(sb, I18n.t("report.schema.same"), result.count(Change.SAME), "");
        sb.append("</tbody></table>\n");
        List<TableDifference> diffs = result.differences();
        if (!objects.isEmpty()) {
            sb.append("<ul>");
            objects.forEach(line -> sb.append("<li>").append(esc(line)).append("</li>\n"));
            sb.append("</ul>\n");
        }
        if (diffs.isEmpty()) {
            if (objects.isEmpty()) {
                sb.append("<p>").append(esc(I18n.t("features.compare.noDifferences"))).append("</p>\n");
            }
        } else {
            sb.append("<h2>").append(esc(I18n.t("report.schema.differences"))).append("</h2>\n");
            sb.append("<table><thead><tr><th>").append(esc(I18n.t("report.schema.table"))).append("</th><th>")
                    .append(esc(I18n.t("report.schema.object"))).append("</th><th>")
                    .append(esc(I18n.t("report.schema.change"))).append("</th><th>")
                    .append(esc(I18n.t("report.schema.inSource"))).append("</th><th>")
                    .append(esc(I18n.t("report.schema.inTarget"))).append("</th></tr></thead><tbody>\n");
            for (TableDifference t : diffs) {
                if (t.items().isEmpty()) {
                    sb.append("<tr class=\"").append(css(t.change())).append("\"><td><strong>").append(esc(t.name()))
                            .append("</strong></td><td>").append(esc(I18n.t("report.schema.wholeTable")))
                            .append("</td><td>").append(esc(changeLabel(t.change()))).append("</td><td></td><td></td>")
                            .append("</tr>\n");
                    continue;
                }
                for (ItemDifference d : t.items()) {
                    sb.append("<tr class=\"").append(css(d.change())).append("\"><td><strong>").append(esc(t.name()))
                            .append("</strong></td><td>").append(esc(itemLabel(d)))
                            .append("</td><td>").append(esc(changeLabel(d.change()))).append("</td><td><code>")
                            .append(esc(d.source())).append("</code></td><td><code>").append(esc(d.target()))
                            .append("</code></td></tr>\n");
                }
            }
            sb.append("</tbody></table>\n");
        }
        if (script != null && !script.isBlank()) {
            sb.append("<h2>").append(esc(I18n.t("features.compare.script"))).append("</h2>\n<pre><code>")
                    .append(esc(script)).append("</code></pre>\n");
        }
        return sb.append("</body>\n</html>\n").toString();
    }

    /**
     * Il rapporto del confronto dei dati.
     *
     * @param left il nome della parte sinistra
     * @param right il nome della parte destra
     */
    public static String dataHtml(String left, String right, DataCompare.Result r) {
        StringBuilder sb = start(I18n.t("report.data.title"));
        sb.append("<p class=\"sub\">").append(esc(I18n.t("report.data.sides", left, right))).append("<br>")
                .append(esc(I18n.t("report.generated", now()))).append("</p>\n");
        sb.append("<table class=\"summary\"><tbody>\n");
        summaryRow(sb, I18n.t("report.data.leftRows"), r.leftRows(), "");
        summaryRow(sb, I18n.t("report.data.rightRows"), r.rightRows(), "");
        summaryRow(sb, I18n.t("datacompare.onlyLeft"), r.onlyLeft(), "added");
        summaryRow(sb, I18n.t("datacompare.onlyRight"), r.onlyRight(), "removed");
        summaryRow(sb, I18n.t("datacompare.different"), r.different(), "changed");
        summaryRow(sb, I18n.t("datacompare.equal"), r.equal(), "");
        sb.append("</tbody></table>\n");
        for (String note : coverage(r)) {
            sb.append("<p><strong>").append(esc(note)).append("</strong></p>\n");
        }
        if (r.truncated()) {
            sb.append("<p><strong>").append(esc(I18n.t("datacompare.truncated", r.differences().size())))
                    .append("</strong></p>\n");
        }
        if (!r.differences().isEmpty()) {
            sb.append("<table><thead><tr><th>").append(esc(I18n.t("datacompare.kind"))).append("</th><th>")
                    .append(esc(I18n.t("datacompare.side"))).append("</th>");
            for (String c : r.columns()) {
                sb.append("<th>").append(esc(c)).append("</th>");
            }
            sb.append("</tr></thead><tbody>\n");
            for (DataCompare.Difference d : r.differences()) {
                switch (d.kind()) {
                    case ONLY_LEFT -> row(sb, "added", I18n.t("datacompare.onlyLeft"), "←", d.left(), List.of());
                    case ONLY_RIGHT -> row(sb, "removed", I18n.t("datacompare.onlyRight"), "→", d.right(), List.of());
                    case DIFFERENT -> {
                        row(sb, "", I18n.t("datacompare.different"), "←", d.left(), d.changed());
                        row(sb, "", "", "→", d.right(), d.changed());
                    }
                }
            }
            sb.append("</tbody></table>\n");
        }
        return sb.append("</body>\n</html>\n").toString();
    }

    /**
     * Che cosa il confronto dei dati non ha guardato, una frase per voce: le colonne che ha una parte sola
     * e, se in comune c'è solo la chiave, che si è vista solo la presenza delle righe. Vuoto se niente.
     */
    public static List<String> coverage(DataCompare.Result r) {
        List<String> out = new ArrayList<>();
        if (!r.leftOnlyColumns().isEmpty()) {
            out.add(I18n.t("datacompare.notComparedLeft", r.leftOnlyColumns().size(),
                    String.join(", ", r.leftOnlyColumns())));
        }
        if (!r.rightOnlyColumns().isEmpty()) {
            out.add(I18n.t("datacompare.notComparedRight", r.rightOnlyColumns().size(),
                    String.join(", ", r.rightOnlyColumns())));
        }
        if (r.keyOnly()) {
            out.add(I18n.t("datacompare.keyOnly"));
        }
        return out;
    }

    private static void row(StringBuilder sb, String css, String kind, String side, List<Object> values,
            List<Integer> changed) {
        sb.append("<tr").append(css.isEmpty() ? "" : " class=\"" + css + "\"").append("><td>").append(esc(kind))
                .append("</td><td>").append(side).append("</td>");
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            sb.append("<td").append(changed.contains(i) ? " class=\"cell-changed\"" : "").append('>')
                    .append(v == null ? "<span class=\"null\">NULL</span>" : esc(display(v))).append("</td>");
        }
        sb.append("</tr>\n");
    }

    /** Il testo di un valore del confronto, come nella griglia. */
    public static String display(Object v) {
        if (v == null) {
            return "NULL";
        }
        if (v instanceof byte[] bytes) {
            String hex = java.util.HexFormat.of().formatHex(bytes, 0, Math.min(bytes.length, 32));
            return "0x" + hex + (bytes.length > 32 ? "… (" + bytes.length + " byte)" : "");
        }
        if (v instanceof java.math.BigDecimal b) {
            return b.toPlainString();
        }
        return v instanceof java.time.temporal.Temporal ? DataCompare.text(v) : v.toString();
    }

    private static StringBuilder start(String title) {
        StringBuilder sb = new StringBuilder("<!DOCTYPE html>\n<html lang=\"").append(esc(I18n.t("doc.lang")))
                .append("\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"generator\" content=\"Deer Client\">\n")
                .append("<title>").append(esc(title)).append("</title>\n<style>\n").append(CSS)
                .append("</style>\n</head>\n<body>\n<h1>").append(esc(title)).append("</h1>\n");
        return sb;
    }

    private static void summaryRow(StringBuilder sb, String label, long n, String css) {
        sb.append("<tr").append(css.isEmpty() ? "" : " class=\"" + css + "\"").append("><td>").append(esc(label))
                .append("</td><td>").append(n).append("</td></tr>\n");
    }

    private static String css(Change c) {
        return switch (c) {
            case ADDED -> "added";
            case REMOVED -> "removed";
            case CHANGED -> "changed";
            case SAME -> "";
        };
    }

    private static String changeLabel(Change c) {
        return switch (c) {
            case ADDED -> I18n.t("report.schema.onlySource");
            case REMOVED -> I18n.t("report.schema.onlyTarget");
            case CHANGED -> I18n.t("report.schema.different");
            case SAME -> I18n.t("report.schema.same");
        };
    }

    private static String itemLabel(ItemDifference d) {
        String type = switch (d.type()) {
            case COLUMN -> I18n.t("report.schema.column");
            case PRIMARY_KEY -> I18n.t("doc.primaryKey");
            case INDEX -> I18n.t("report.schema.index");
            case FOREIGN_KEY -> I18n.t("report.schema.foreignKey");
            case COMMENT -> I18n.t("doc.comment");
            case STRUCTURE -> I18n.t("report.schema.structure");
        };
        return type + " " + d.name();
    }

    private static String now() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    private static String esc(String s) {
        return SchemaDocumentation.esc(s);
    }
}
