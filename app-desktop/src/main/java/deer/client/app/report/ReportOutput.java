package deer.client.app.report;

import deer.client.app.print.PrintOptions;
import deer.client.app.print.ReportPdf;
import deer.client.db.ColumnInfo;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Le uscite di un report: PDF, HTML ed Excel, secondo l'estensione del file. */
final class ReportOutput {
    private ReportOutput() {}

    /** Titolo, intestazione e piè di pagina con i parametri al loro posto. */
    record Texts(String title, String header, String footer) {}

    static Texts texts(ReportDefinition definition, Map<String, String> values) {
        return new Texts(definition.title(), fill(definition.header(), values), fill(definition.footer(), values));
    }

    static String fill(String text, Map<String, String> values) {
        String out = text.replace("{date}", java.time.LocalDate.now().toString());
        for (var e : values.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", e.getValue());
        }
        return out;
    }

    static byte[] pdf(Texts texts, List<ReportData.Part> parts, String pageWord, PrintOptions options) {
        return ReportPdf.write(texts.title(), texts.header(), texts.footer(), parts, pageWord, options);
    }

    static void write(Path file, Texts texts, List<ReportData.Part> parts, String pageWord) throws IOException {
        String name = String.valueOf(file.getFileName()).toLowerCase(Locale.ROOT);
        if (name.endsWith(".html") || name.endsWith(".htm")) {
            Files.writeString(file, html(texts, parts));
        } else if (name.endsWith(".xlsx")) {
            xlsx(file, parts);
        } else if (name.endsWith(".pdf")) {
            Files.write(file, pdf(texts, parts, pageWord, PrintOptions.DEFAULT));
        } else {
            throw new IOException(file.toString());
        }
    }

    /** Un foglio solo: le parti una sotto l'altra, con le colonne della più larga. */
    private static void xlsx(Path file, List<ReportData.Part> parts) throws IOException {
        int width = Math.max(1, parts.stream().mapToInt(p -> p.columns().size()).max().orElse(1));
        List<ColumnInfo> columns = new ArrayList<>();
        for (int i = 0; i < width; i++) {
            String label = parts.isEmpty() || i >= parts.getFirst().columns().size() ? ""
                    : parts.getFirst().columns().get(i);
            columns.add(new ColumnInfo(label, "VARCHAR", Types.VARCHAR, "", 0, 0));
        }
        try (RowWriter out = Exporters.open(ExportFormat.XLSX, file, ExportOptions.defaults())) {
            out.start(columns);
            for (int p = 0; p < parts.size(); p++) {
                ReportData.Part part = parts.get(p);
                if (p > 0) {
                    out.row(pad(List.of(), width));
                    out.row(pad(List.of(part.title()), width));
                    out.row(pad(new ArrayList<>(part.columns()), width));
                }
                for (ReportData.Row row : part.rows()) {
                    if (row.kind() != ReportData.Kind.BREAK) {
                        out.row(pad(row.cells().stream().map(ReportOutput::cell).toList(), width));
                    }
                }
            }
            out.end();
        }
    }

    private static Object cell(String text) {
        // Un codice con zeri davanti resta un testo.
        return text != null && text.matches("-?(0|[1-9]\\d{0,14})(\\.\\d+)?") ? new BigDecimal(text) : text;
    }

    private static List<Object> pad(List<?> values, int width) {
        List<Object> out = new ArrayList<>(values);
        while (out.size() < width) {
            out.add("");
        }
        return out;
    }

    static String html(Texts texts, List<ReportData.Part> parts) {
        StringBuilder out = new StringBuilder("<!doctype html><meta charset=\"utf-8\"><title>")
                .append(escape(texts.title()))
                .append("</title><style>table{border-collapse:collapse;margin-bottom:1em}td,th{border:1px solid #888;"
                        + "padding:2px 6px;white-space:pre-wrap}thead{display:table-header-group}.sum td{font-weight:bold}"
                        + ".break{break-before:page}</style><h1>")
                .append(escape(texts.title())).append("</h1>");
        if (!texts.header().isEmpty()) {
            out.append("<p>").append(escape(texts.header()));
        }
        for (ReportData.Part part : parts) {
            out.append("<div").append(part.newPage() ? " class=\"break\"" : "").append('>');
            if (!part.title().isEmpty()) {
                out.append("<h2>").append(escape(part.title())).append("</h2>");
            }
            if (part.chart() != null) {
                bars(out, part.chart());
            }
            table(out, part.columns());
            for (ReportData.Row row : part.rows()) {
                if (row.kind() == ReportData.Kind.BREAK) {
                    out.append("</tbody></table><div class=\"break\"></div>");
                    table(out, part.columns());
                    continue;
                }
                out.append(row.kind() == ReportData.Kind.DATA ? "<tr>" : "<tr class=\"sum\">");
                for (int i = 0; i < row.cells().size(); i++) {
                    String color = row.colors().get(i);
                    out.append("<td").append(color == null ? ""
                            : " style=\"background:" + escape(css(color)) + "\"").append('>')
                            .append(escape(row.cells().get(i)));
                }
            }
            out.append("</tbody></table></div>");
        }
        if (!texts.footer().isEmpty()) {
            out.append("<p>").append(escape(texts.footer()));
        }
        return out.toString();
    }

    private static void table(StringBuilder out, List<String> columns) {
        out.append("<table><thead><tr>");
        columns.forEach(c -> out.append("<th>").append(escape(c)));
        out.append("</thead><tbody>");
    }

    /** Nell'HTML il grafico è sempre a barre orizzontali, con il valore scritto accanto. */
    private static void bars(StringBuilder out, ReportData.Series chart) {
        double max = chart.points().values().stream().mapToDouble(v -> Math.abs(v.doubleValue())).max().orElse(1);
        out.append("<table>");
        chart.points().forEach((label, value) -> out.append("<tr><td>").append(escape(label))
                .append("<td><div style=\"background:#4477aa;height:10px;width:")
                .append(Math.round(max == 0 ? 0 : Math.abs(value.doubleValue()) / max * 300)).append("px\"></div><td>")
                .append(value.toPlainString()));
        out.append("</table>");
    }

    private static String css(String color) {
        return switch (color) {
            case "red" -> "#f8c8c8";
            case "yellow" -> "#fdf0a8";
            case "green" -> "#c8ecc8";
            default -> "#ddd";
        };
    }

    private static String escape(String s) {
        return s == null ? "NULL" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
