package deer.client.app.print;

import deer.client.app.report.ReportData;
import java.awt.Color;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Il report sul foglio: intestazione e piè su ogni pagina, colonne ripetute,
 * testi lunghi mandati a capo nella cella, grafici e celle colorate.
 */
public final class ReportPdf {
    private static final Color[] SLICES = {new Color(0x4477aa), new Color(0xee6677), new Color(0x228833),
        new Color(0xccbb44), new Color(0x66ccee), new Color(0xaa3377), new Color(0x999999)};

    private final Paper paper;
    private final PrintOptions options;
    private final String title;
    private final String header;
    private final String footer;
    private final String pageWord;
    private final float size;
    private final float leading;
    private int page;
    private float y;

    private ReportPdf(Paper paper, PrintOptions options, String title, String header, String footer, String pageWord) {
        this.paper = paper;
        this.options = options;
        this.title = title;
        this.header = header;
        this.footer = footer;
        this.pageWord = pageWord;
        this.size = 8f * options.scale() / 100;
        this.leading = size * 1.35f;
    }

    public static byte[] write(String title, String header, String footer, List<ReportData.Part> parts,
            String pageWord, PrintOptions options) {
        try (Paper paper = new Paper()) {
            ReportPdf out = new ReportPdf(paper, options, title, header, footer, pageWord);
            out.newPage();
            for (ReportData.Part part : parts) {
                out.part(part);
            }
            return paper.toBytes(options.pages());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private float wide() {
        return options.width() - 2 * options.margin();
    }

    private void newPage() {
        paper.newPage(options.width(), options.height());
        page++;
        y = options.height() - options.margin() - leading;
        paper.text(options.margin(), y, title + " · " + pageWord + " " + page, size, true, Color.BLACK);
        for (String line : header.split("\n")) {
            if (!line.isEmpty()) {
                y -= leading;
                paper.text(options.margin(), y, line, size, false, Color.BLACK);
            }
        }
        float at = options.margin();
        for (String line : footer.split("\n")) {
            paper.text(options.margin(), at, line, size, false, Color.DARK_GRAY);
            at -= leading;
        }
        y -= leading;
    }

    private float bottom() {
        return options.margin() + (footer.isEmpty() ? 0 : leading * 1.5f);
    }

    private void part(ReportData.Part part) throws IOException {
        if (part.newPage() || y - leading * 4 < bottom()) {
            newPage();
        }
        if (!part.title().isEmpty()) {
            y -= leading * 1.5f;
            paper.text(options.margin(), y, part.title(), size * 1.25f, true, Color.BLACK);
        }
        if (part.chart() != null) {
            chart(part.chart());
        }
        float[] widths = widths(part);
        List<String> names = part.columns();
        row(names, null, widths, true);
        for (ReportData.Row row : part.rows()) {
            if (row.kind() == ReportData.Kind.BREAK) {
                newPage();
                row(names, null, widths, true);
                continue;
            }
            if (y - height(row.cells(), widths) < bottom()) {
                newPage();
                row(names, null, widths, true);
            }
            row(row.cells(), row.colors(), widths, row.kind() != ReportData.Kind.DATA);
        }
        y -= leading;
    }

    /** Larghezze secondo il contenuto, ridotte in proporzione se non stanno: nulla si taglia, si va a capo. */
    private float[] widths(ReportData.Part part) {
        float[] widths = new float[part.columns().size()];
        for (int c = 0; c < widths.length; c++) {
            int chars = part.columns().get(c).length();
            for (ReportData.Row row : part.rows()) {
                if (row.kind() != ReportData.Kind.BREAK) {
                    chars = Math.max(chars, String.valueOf(row.cells().get(c)).length());
                }
            }
            widths[c] = (Math.min(60, Math.max(4, chars)) + 2) * size * 0.6f;
        }
        float total = 0;
        for (float w : widths) {
            total += w;
        }
        if (total > wide()) {
            for (int c = 0; c < widths.length; c++) {
                widths[c] *= wide() / total;
            }
        }
        return widths;
    }

    private List<String> wrap(String cell, float width) {
        List<String> out = new ArrayList<>();
        for (String line : String.valueOf(cell).replace("\r", "").replace('\t', ' ').split("\n", -1)) {
            do {
                int n = line.isEmpty() ? 0 : Paper.fitting(line, Math.max(1, width - size * 0.6f), size);
                int space = n < line.length() ? line.lastIndexOf(' ', n) : -1;
                if (space > n / 2) {
                    n = space + 1;
                }
                out.add(line.substring(0, n));
                line = line.substring(n);
            } while (!line.isEmpty());
        }
        return out;
    }

    private float height(List<String> cells, float[] widths) {
        int lines = 1;
        for (int c = 0; c < widths.length; c++) {
            lines = Math.max(lines, wrap(cells.get(c), widths[c]).size());
        }
        return lines * leading;
    }

    /** Una riga; più alta di una pagina intera prosegue su quella dopo. */
    private void row(List<String> cells, List<String> colors, float[] widths, boolean strong) throws IOException {
        List<List<String>> wrapped = new ArrayList<>();
        int lines = 1;
        for (int c = 0; c < widths.length; c++) {
            wrapped.add(wrap(cells.get(c), widths[c]));
            lines = Math.max(lines, wrapped.get(c).size());
        }
        for (int i = 0; i < lines; i++) {
            if (y - leading < bottom()) {
                newPage();
            }
            y -= leading;
            float x = options.margin();
            for (int c = 0; c < widths.length; c++) {
                if (colors != null && colors.get(c) != null) {
                    paper.content().setNonStrokingColor(color(colors.get(c)));
                    paper.content().addRect(x, y - size * 0.3f, widths[c], leading);
                    paper.content().fill();
                }
                if (i < wrapped.get(c).size()) {
                    paper.text(x, y, wrapped.get(c).get(i), size, strong, Color.BLACK);
                }
                x += widths[c];
            }
        }
    }

    private static Color color(String name) {
        return switch (name) {
            case "red" -> new Color(0xf8c8c8);
            case "yellow" -> new Color(0xfdf0a8);
            case "green" -> new Color(0xc8ecc8);
            default -> new Color(0xdddddd);
        };
    }

    private void chart(ReportData.Series chart) throws IOException {
        float height = 150;
        if (y - height - leading < bottom()) {
            newPage();
        }
        y -= height + leading;
        var out = paper.content();
        float left = options.margin();
        List<Map.Entry<String, BigDecimal>> points = new ArrayList<>(chart.points().entrySet());
        double max = points.stream().mapToDouble(p -> Math.abs(p.getValue().doubleValue())).max().orElse(1);
        max = max == 0 ? 1 : max;
        if ("pie".equals(chart.type())) {
            double sum = points.stream().mapToDouble(p -> Math.max(0, p.getValue().doubleValue())).sum();
            float radius = height / 2;
            double angle = 0;
            float legend = y + height - size;
            for (int i = 0; i < points.size(); i++) {
                double share = sum == 0 ? 0 : Math.max(0, points.get(i).getValue().doubleValue()) / sum;
                out.setNonStrokingColor(SLICES[i % SLICES.length]);
                out.moveTo(left + radius, y + radius);
                int steps = Math.max(1, (int) (share * 90));
                for (int s = 0; s <= steps; s++) {
                    double a = angle + 2 * Math.PI * share * s / steps;
                    out.lineTo(left + radius + (float) (radius * Math.sin(a)),
                            y + radius + (float) (radius * Math.cos(a)));
                }
                out.closePath();
                out.fill();
                angle += 2 * Math.PI * share;
                if (legend > y) {
                    out.setNonStrokingColor(SLICES[i % SLICES.length]);
                    out.addRect(left + height + 14, legend, size, size);
                    out.fill();
                    paper.text(left + height + 14 + size * 1.5f, legend, points.get(i).getKey() + "  "
                            + points.get(i).getValue().toPlainString(), size, false, Color.BLACK);
                    legend -= leading;
                }
            }
            return;
        }
        float slot = wide() / points.size();
        float room = height - leading * 2;
        float base = y + leading;
        boolean line = "line".equals(chart.type());
        out.setStrokingColor(SLICES[0]);
        for (int i = 0; i < points.size(); i++) {
            float high = (float) (Math.abs(points.get(i).getValue().doubleValue()) / max * room);
            float x = left + i * slot;
            if (line) {
                if (i == 0) {
                    out.moveTo(x + slot / 2, base + high);
                } else {
                    out.lineTo(x + slot / 2, base + high);
                }
            } else {
                out.setNonStrokingColor(SLICES[0]);
                out.addRect(x + slot * 0.15f, base, slot * 0.7f, high);
                out.fill();
            }
        }
        if (line) {
            out.stroke();
        }
        for (int i = 0; i < points.size(); i++) {
            float x = left + i * slot + 1;
            String label = points.get(i).getKey();
            String value = points.get(i).getValue().toPlainString();
            if (!label.isEmpty() && slot > size) {
                paper.text(x, y, label.substring(0, Paper.fitting(label, slot - 2, size)), size, false, Color.BLACK);
                float high = (float) (Math.abs(points.get(i).getValue().doubleValue()) / max * room);
                if (Paper.width(value, size, false) <= slot) {
                    paper.text(x, base + high + 2, value, size, false, Color.BLACK);
                }
            }
        }
    }
}
