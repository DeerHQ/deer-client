package deer.client.app.notebook;

import deer.client.app.I18n;
import deer.client.app.save.DocumentSaving;
import deer.client.app.save.WriteBehind;
import deer.client.app.widgets.MarkdownText;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import javax.imageio.ImageIO;

/**
 * L'export di un notebook. In HTML è un file solo: lo stile è dentro il
 * file, i grafici sono PNG in {@code data:}, niente script e niente
 * risorse esterne. In PDF è scritto da {@link SimplePdf}, senza librerie.
 * In tutti e due vanno i risultati salvati, cioè con i valori sensibili
 * già mascherati ({@link NotebookResults}).
 */
public final class NotebookExport {
    /** Righe di una tabella nell'export, al massimo. */
    public static final int MAX_EXPORT_ROWS = 200;

    /**
     * L'immagine di un grafico.
     *
     * @param argb i pixel, riga per riga
     */
    public record ChartImage(int width, int height, int[] argb) {}

    private static final String CSS = """
            body{font-family:-apple-system,"Segoe UI",Roboto,Helvetica,Arial,sans-serif;color:#1d1d1f;\
            background:#ffffff;max-width:960px;margin:32px auto;padding:0 24px;line-height:1.5}
            h1.nb-title{font-size:28px;margin-bottom:4px}
            .nb-meta{color:#5f5e58;font-size:13px}
            .nb-cell{margin:22px 0}
            .nb-head{color:#5f5e58;font-size:12px;margin-bottom:4px}
            pre{background:#f5f5f3;border:1px solid #e3e2dc;border-radius:6px;padding:10px 12px;overflow:auto;\
            font:13px/1.45 ui-monospace,Menlo,Consolas,monospace}
            code{font-family:ui-monospace,Menlo,Consolas,monospace;background:#f1f1ee;padding:1px 4px;border-radius:4px}
            pre code{background:none;padding:0}
            table{border-collapse:collapse;font-size:13px;margin-top:6px}
            th,td{border:1px solid #e3e2dc;padding:4px 8px;text-align:left;vertical-align:top}
            th{background:#f5f5f3}
            td.nb-null{color:#8a8984;font-style:italic}
            .nb-error{color:#b42622}
            .nb-note{color:#5f5e58;font-size:12px}
            blockquote{border-left:3px solid #d5d4ce;margin:8px 0;padding:2px 12px;color:#4b4a45}
            img{max-width:100%;border:1px solid #e3e2dc;border-radius:6px}
            """;

    private NotebookExport() {}

    /** Data e ora del risultato, nella lingua dell'interfaccia. */
    static String when(String iso) {
        try {
            return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(I18n.locale())
                    .withZone(ZoneId.systemDefault()).format(Instant.parse(iso));
        } catch (RuntimeException e) {
            return iso == null ? "" : iso;
        }
    }

    /** La riga che descrive un risultato: quando, quante righe, quante salvate. */
    public static String summary(Notebook.Result r) {
        if (r.error() != null) {
            return I18n.t("notebook.result.error", when(r.ranAt()));
        }
        if (r.updateCount() != null) {
            return I18n.t("notebook.result.updated", when(r.ranAt()), r.updateCount());
        }
        String rows = r.moreRows() ? I18n.t("notebook.result.rowsMore", r.rowCount())
                : I18n.t("notebook.result.rows", r.rowCount());
        String text = I18n.t("notebook.result.ran", when(r.ranAt()), rows);
        if (r.truncated()) {
            text += " · " + I18n.t("notebook.result.saved", r.rows().size());
        }
        if (r.masked() != null) {
            text += " · " + I18n.t("notebook.result.masked", String.join(", ", r.masked()));
        }
        return text;
    }

    /** Il risultato di una cella in una riga, che dice anche se il testo della cella è cambiato dopo. */
    static String summary(Notebook.Cell c) {
        return summary(c.result()) + (c.outdated() ? " · " + I18n.t("notebook.result.outdated") : "");
    }

    // ------------------------------------------------------------------ HTML

    /** Che cosa esportare: si compone e si scrive fuori dal thread JavaFX. */
    record Job(Notebook notebook, Map<String, ChartImage> charts, boolean pdf) {}

    /**
     * Le esportazioni passano da {@link DocumentSaving} come i salvataggi:
     * in coda con le altre scritture dello stesso file, e una fallita mentre si esce
     * ferma l'uscita.
     */
    static DocumentSaving<Job> exporting(WriteBehind writes, Executor ui) {
        return new DocumentSaving<>(writes, ui, (job, target) -> {
            if (job.pdf()) {
                Files.write(target, pdf(job.notebook(), job.charts()));
            } else {
                Files.writeString(target, html(job.notebook(), job.charts()), StandardCharsets.UTF_8);
            }
        });
    }

    /**
     * Il notebook in HTML autonomo.
     *
     * @param charts i grafici, per identificativo della cella
     */
    public static String html(Notebook nb, Map<String, ChartImage> charts) throws IOException {
        StringBuilder sb = new StringBuilder();
        String title = nb.title().isBlank() ? I18n.t("notebook.untitled") : nb.title();
        sb.append("<!DOCTYPE html>\n<html lang=\"").append(I18n.locale().getLanguage()).append("\">\n<head>\n")
                .append("<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width\">\n")
                .append("<meta name=\"generator\" content=\"Deer Client\">\n<title>").append(esc(title))
                .append("</title>\n<style>\n").append(CSS).append("</style>\n</head>\n<body>\n");
        sb.append("<h1 class=\"nb-title\">").append(esc(title)).append("</h1>\n<p class=\"nb-meta\">")
                .append(esc(I18n.t("notebook.export.generated", when(Instant.now().toString())))).append("</p>\n");
        for (Notebook.Cell c : nb.cells()) {
            sb.append("<section class=\"nb-cell nb-").append(c.kind().name().toLowerCase(java.util.Locale.ROOT))
                    .append("\">\n");
            switch (c.kind()) {
                case MARKDOWN -> sb.append(MarkdownText.toHtml(c.text()));
                case SQL -> sqlHtml(sb, c);
                case CHART -> {
                    ChartImage img = charts.get(c.id());
                    String source = c.chart() == null || c.chart().source() == null ? "" : c.chart().source();
                    sb.append("<div class=\"nb-head\">").append(esc(I18n.t("notebook.chart.of", source)))
                            .append("</div>\n");
                    if (img == null) {
                        sb.append("<p class=\"nb-note\">").append(esc(I18n.t("notebook.chart.none"))).append("</p>\n");
                    } else {
                        sb.append("<img alt=\"").append(esc(I18n.t("notebook.chart.of", source)))
                                .append("\" src=\"data:image/png;base64,").append(Base64.getEncoder()
                                        .encodeToString(png(img))).append("\">\n");
                    }
                }
            }
            sb.append("</section>\n");
        }
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    private static void sqlHtml(StringBuilder sb, Notebook.Cell c) {
        String conn = c.connection() == null || c.connection().name() == null ? "" : " · " + c.connection().name();
        sb.append("<div class=\"nb-head\">").append(esc(c.label() + conn)).append("</div>\n<pre><code>")
                .append(esc(c.text())).append("</code></pre>\n");
        Notebook.Result r = c.result();
        if (r == null) {
            sb.append("<p class=\"nb-note\">").append(esc(I18n.t("notebook.result.none"))).append("</p>\n");
            return;
        }
        sb.append("<p class=\"nb-note\">").append(esc(summary(c))).append("</p>\n");
        if (r.error() != null) {
            sb.append("<pre class=\"nb-error\">").append(esc(r.error())).append("</pre>\n");
            return;
        }
        if (r.columns().isEmpty()) {
            return;
        }
        sb.append("<table>\n<thead><tr>");
        for (Notebook.Column col : r.columns()) {
            sb.append("<th>").append(esc(col.name())).append("</th>");
        }
        sb.append("</tr></thead>\n<tbody>\n");
        int n = 0;
        for (List<String> row : r.rows()) {
            if (n++ >= MAX_EXPORT_ROWS) {
                break;
            }
            sb.append("<tr>");
            for (int i = 0; i < r.columns().size(); i++) {
                String v = i < row.size() ? row.get(i) : null;
                if (v == null) {
                    sb.append("<td class=\"nb-null\">NULL</td>");
                } else {
                    sb.append("<td>").append(esc(v)).append("</td>");
                }
            }
            sb.append("</tr>\n");
        }
        sb.append("</tbody>\n</table>\n");
    }

    private static String esc(String s) {
        return MarkdownText.escape(s == null ? "" : s);
    }

    /** L'immagine in PNG. */
    static byte[] png(ChartImage img) throws IOException {
        BufferedImage b = new BufferedImage(img.width(), img.height(), BufferedImage.TYPE_INT_ARGB);
        b.setRGB(0, 0, img.width(), img.height(), img.argb(), 0, img.width());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(b, "png", out)) {
            throw new IOException(I18n.t("png.noWriter"));
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ PDF

    /** Il notebook in PDF. */
    public static byte[] pdf(Notebook nb, Map<String, ChartImage> charts) {
        SimplePdf pdf = new SimplePdf();
        String title = nb.title().isBlank() ? I18n.t("notebook.untitled") : nb.title();
        pdf.paragraph(title, SimplePdf.Font.BOLD, 20, 0);
        pdf.paragraph(I18n.t("notebook.export.generated", when(Instant.now().toString())), SimplePdf.Font.REGULAR, 9,
                0);
        pdf.space(8);
        for (Notebook.Cell c : nb.cells()) {
            switch (c.kind()) {
                case MARKDOWN -> markdownPdf(pdf, c.text());
                case SQL -> sqlPdf(pdf, c);
                case CHART -> {
                    String source = c.chart() == null || c.chart().source() == null ? "" : c.chart().source();
                    pdf.paragraph(I18n.t("notebook.chart.of", source), SimplePdf.Font.ITALIC, 9, 0);
                    ChartImage img = charts.get(c.id());
                    if (img == null) {
                        pdf.paragraph(I18n.t("notebook.chart.none"), SimplePdf.Font.REGULAR, 9, 0);
                    } else {
                        pdf.image(img.width(), img.height(), img.argb());
                    }
                }
            }
            pdf.space(10);
        }
        return pdf.toBytes();
    }

    private static void markdownPdf(SimplePdf pdf, String text) {
        for (MarkdownText.Block b : MarkdownText.parse(text)) {
            switch (b) {
                case MarkdownText.Heading h -> {
                    pdf.space(4);
                    pdf.paragraph(MarkdownText.plain(h.inlines()), SimplePdf.Font.BOLD,
                            Math.max(11, 19 - h.level() * 2), 0);
                }
                case MarkdownText.Paragraph p -> pdf.paragraph(MarkdownText.plain(p.inlines()),
                        SimplePdf.Font.REGULAR, 10.5, 0);
                case MarkdownText.Quote q -> pdf.paragraph(MarkdownText.plain(q.inlines()), SimplePdf.Font.ITALIC,
                        10.5, 14);
                case MarkdownText.Rule r -> pdf.rule();
                case MarkdownText.CodeBlock cb -> pdf.paragraph(cb.text(), SimplePdf.Font.MONO, 9, 8);
                case MarkdownText.ListBlock l -> {
                    int n = 1;
                    for (List<MarkdownText.Inline> item : l.items()) {
                        String mark = l.ordered() ? n++ + ". " : "• ";
                        pdf.paragraph(mark + MarkdownText.plain(item), SimplePdf.Font.REGULAR, 10.5, 10);
                    }
                }
            }
            pdf.space(3);
        }
    }

    private static void sqlPdf(SimplePdf pdf, Notebook.Cell c) {
        String conn = c.connection() == null || c.connection().name() == null ? "" : " · " + c.connection().name();
        pdf.paragraph(c.label() + conn, SimplePdf.Font.ITALIC, 9, 0);
        pdf.paragraph(c.text(), SimplePdf.Font.MONO, 9, 8);
        Notebook.Result r = c.result();
        if (r == null) {
            pdf.paragraph(I18n.t("notebook.result.none"), SimplePdf.Font.ITALIC, 9, 0);
            return;
        }
        pdf.space(2);
        pdf.paragraph(summary(c), SimplePdf.Font.ITALIC, 9, 0);
        if (r.error() != null) {
            pdf.paragraph(r.error(), SimplePdf.Font.MONO, 9, 8);
            return;
        }
        if (r.columns().isEmpty()) {
            return;
        }
        table(pdf, r);
    }

    /** La tabella in caratteri a larghezza fissa: ogni colonna larga quanto serve, entro la pagina. */
    private static void table(SimplePdf pdf, Notebook.Result r) {
        double size = 8;
        int maxChars = (int) (SimplePdf.contentWidth() / (0.6 * size));
        int n = r.columns().size();
        int[] widths = new int[n];
        List<List<String>> rows = new ArrayList<>();
        for (List<String> row : r.rows()) {
            if (rows.size() >= MAX_EXPORT_ROWS) {
                break;
            }
            rows.add(row);
        }
        for (int i = 0; i < n; i++) {
            widths[i] = Math.min(28, r.columns().get(i).name().length());
            for (List<String> row : rows) {
                String v = i < row.size() && row.get(i) != null ? row.get(i) : "NULL";
                widths[i] = Math.min(28, Math.max(widths[i], v.length()));
            }
            widths[i] = Math.max(1, widths[i]);
        }
        int total = 0;
        for (int w : widths) {
            total += w + 2;
        }
        while (total > maxChars) {
            int widest = 0;
            for (int i = 1; i < n; i++) {
                if (widths[i] > widths[widest]) {
                    widest = i;
                }
            }
            if (widths[widest] <= 3) {
                break;
            }
            widths[widest]--;
            total--;
        }
        List<String> head = r.columns().stream().map(Notebook.Column::name).toList();
        double h = size * 1.4;
        double base = pdf.line(h);
        pdf.box(SimplePdf.MARGIN, base - 2, SimplePdf.contentWidth(), h, 0.93);
        pdf.text(SimplePdf.MARGIN + 2, base + 1, row(head, widths), SimplePdf.Font.MONO_BOLD, size);
        for (List<String> row : rows) {
            List<String> cells = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                cells.add(i < row.size() && row.get(i) != null ? row.get(i) : "NULL");
            }
            base = pdf.line(h);
            pdf.text(SimplePdf.MARGIN + 2, base + 1, row(cells, widths), SimplePdf.Font.MONO, size);
        }
    }

    private static String row(List<String> cells, int[] widths) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            String v = i < cells.size() ? cells.get(i).replace('\n', ' ') : "";
            if (v.length() > widths[i]) {
                v = v.substring(0, Math.max(0, widths[i] - 1)) + "…";
            }
            sb.append(v).append(" ".repeat(widths[i] - v.length() + 2));
        }
        return sb.toString().stripTrailing();
    }
}
