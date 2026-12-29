package deer.client.app.widgets;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.geometry.Dimension2D;
import javafx.geometry.Point2D;

/**
 * Esportazione SVG del diagramma ER, senza interfaccia: box, colonne con
 * icone, collegamenti con la notazione crow's foot. Usa colori chiari fissi,
 * adatti a documenti e stampe, qualunque sia il tema dell'applicazione.
 */
final class ErSvg {
    private static final String FONT = "-apple-system, 'Segoe UI', 'Helvetica Neue', Arial, sans-serif";
    private static final double PAD = 20;
    private static final double NOTE_FONT_SIZE = 12;

    /**
     * Quanto può essere larga una riga di una nota, misurata in Helvetica. È meno
     * dei 164 pixel tra i margini perché chi apre l'SVG può non avere i font
     * chiesti: DejaVu Sans, il ripiego comune su Linux, è più largo di circa un quinto.
     */
    private static final double NOTE_TEXT_WIDTH = 140;

    private ErSvg() {}

    static String render(ErModel model, Map<String, Point2D> positions, Map<String, Dimension2D> sizes) {
        return render(model, positions, sizes, List.of());
    }

    /** Come {@link #render(ErModel, Map, Map)}, con le note in riquadri gialli sopra le tabelle. */
    static String render(ErModel model, Map<String, Point2D> positions, Map<String, Dimension2D> sizes,
            List<ErNote> notes) {
        return render(model, positions, sizes, notes, ErNotation.CROWS_FOOT);
    }

    /** Come {@link #render(ErModel, Map, Map, List)}, nella notazione data. */
    static String render(ErModel model, Map<String, Point2D> positions, Map<String, Dimension2D> sizes,
            List<ErNote> notes, ErNotation notation) {
        Map<String, ErTable> tables = new HashMap<>();
        Map<String, ErGeometry.Rect> rects = new HashMap<>();
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (ErTable t : model.tables()) {
            Point2D p = positions.get(t.id());
            if (p == null || tables.containsKey(t.id())) {
                continue;
            }
            Dimension2D d = sizes == null ? null : sizes.get(t.id());
            double w = d != null ? d.getWidth() : ErMetrics.estimateWidth(t);
            double h = d != null ? d.getHeight() : ErMetrics.height(t);
            ErGeometry.Rect r = new ErGeometry.Rect(p.getX(), p.getY(), w, h);
            tables.put(t.id(), t);
            rects.put(t.id(), r);
            minX = Math.min(minX, r.x());
            minY = Math.min(minY, r.y());
            maxX = Math.max(maxX, r.maxX() + 50);
            maxY = Math.max(maxY, r.maxY());
        }
        for (ErNote n : notes) {
            minX = Math.min(minX, n.x());
            minY = Math.min(minY, n.y());
            maxX = Math.max(maxX, n.x() + ErDiagramView.NOTE_WIDTH);
            maxY = Math.max(maxY, n.y() + noteHeight(n));
        }
        if (rects.isEmpty() && notes.isEmpty()) {
            minX = 0;
            minY = 0;
            maxX = 0;
            maxY = 0;
        }
        double width = maxX - minX + 2 * PAD;
        double height = maxY - minY + 2 * PAD;
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(num(width)).append("\" height=\"")
                .append(num(height)).append("\" viewBox=\"").append(num(minX - PAD)).append(' ')
                .append(num(minY - PAD)).append(' ').append(num(width)).append(' ').append(num(height))
                .append("\" font-family=\"").append(FONT).append("\" font-size=\"12\">\n");
        sb.append("<rect x=\"").append(num(minX - PAD)).append("\" y=\"").append(num(minY - PAD))
                .append("\" width=\"").append(num(width)).append("\" height=\"").append(num(height))
                .append("\" fill=\"#ffffff\"/>\n");

        sb.append("<g fill=\"none\" stroke=\"#6e7781\" stroke-width=\"1.3\">\n");
        var lanes = ErGeometry.reciprocalLanes(model.links());
        for (ErLink l : model.links()) {
            ErTable from = tables.get(l.fromTableId());
            ErTable to = tables.get(l.toTableId());
            if (from == null || to == null) {
                continue;
            }
            ErGeometry.Route r = ErGeometry.route(rects.get(from.id()),
                    ErMetrics.rowCenter(from, first(l.fromColumns())), rects.get(to.id()),
                    ErMetrics.rowCenter(to, first(l.toColumns())), from.id().equals(to.id()), lanes.get(l));
            sb.append("<path d=\"M").append(num(r.x1())).append(' ').append(num(r.y1())).append(" C")
                    .append(num(r.c1x())).append(' ').append(num(r.c1y())).append(' ').append(num(r.c2x()))
                    .append(' ').append(num(r.c2y())).append(' ').append(num(r.x2())).append(' ')
                    .append(num(r.y2())).append('"');
            if (notation == ErNotation.IDEF1X && !ErMetrics.identifyingLink(from, l) || l.virtual()) {
                sb.append(" stroke-dasharray=\"6 4\"");
            }
            if (l.name() != null && !l.name().isBlank()) {
                sb.append("><title>").append(escape(l.name())).append("</title></path>\n");
            } else {
                sb.append("/>\n");
            }
            marks(sb, ErGeometry.childEnd(notation, l, r.x1(), r.y1(), r.side1()));
            marks(sb, ErGeometry.parentEnd(notation, l, r.x2(), r.y2(), r.side2(), ErMetrics.optionalLink(from, l)));
        }
        sb.append("</g>\n");

        for (ErTable t : model.tables()) {
            ErGeometry.Rect r = rects.get(t.id());
            if (r == null || tables.get(t.id()) != t) {
                continue;
            }
            table(sb, t, r);
        }
        for (ErNote n : notes) {
            rect(sb, n.x(), n.y(), ErDiagramView.NOTE_WIDTH, noteHeight(n), "#fff8c5", "#d4a72c", 6);
            double y = n.y() + 20;
            for (String line : noteLines(n)) {
                text(sb, n.x() + 8, y, line, "#1f2328", "normal", "start");
                y += 16;
            }
        }
        sb.append("</svg>\n");
        return sb.toString();
    }

    private static void table(StringBuilder sb, ErTable t, ErGeometry.Rect r) {
        sb.append("<g>\n");
        sb.append("<title>").append(escape(t.qualifiedName())).append("</title>\n");
        rect(sb, r.x(), r.y(), r.w(), r.h(), "#ffffff", "#d0d7de", 6);
        sb.append("<path d=\"M").append(num(r.x())).append(' ').append(num(r.y() + ErMetrics.HEADER_HEIGHT))
                .append(" V").append(num(r.y() + 6)).append(" Q").append(num(r.x())).append(' ').append(num(r.y()))
                .append(' ').append(num(r.x() + 6)).append(' ').append(num(r.y())).append(" H")
                .append(num(r.maxX() - 6)).append(" Q").append(num(r.maxX())).append(' ').append(num(r.y()))
                .append(' ').append(num(r.maxX())).append(' ').append(num(r.y() + 6)).append(" V")
                .append(num(r.y() + ErMetrics.HEADER_HEIGHT)).append(" Z\" fill=\"#eef3f9\" stroke=\"#d0d7de\"/>\n");
        text(sb, r.x() + ErMetrics.PADDING, r.y() + 17, t.name(), "#1f2328", "bold", null);
        List<ErColumn> cols = t.columns();
        for (int i = 0; i < Math.min(cols.size(), ErMetrics.MAX_ROWS); i++) {
            ErColumn c = cols.get(i);
            double base = r.y() + ErMetrics.HEADER_HEIGHT + i * ErMetrics.ROW_HEIGHT + 13;
            if (c.primaryKey()) {
                text(sb, r.x() + 5, base, "◆", "#b35900", null, null);
            }
            if (c.foreignKey()) {
                text(sb, r.x() + 15, base, "↗", "#2f74c0", null, null);
            }
            text(sb, r.x() + ErMetrics.PADDING + ErMetrics.ICON_WIDTH - 8, base, c.name(), "#1f2328",
                    c.primaryKey() ? "bold" : null, null);
            if (!c.type().isEmpty()) {
                text(sb, r.maxX() - ErMetrics.PADDING, base, c.type(), "#6e7781", null, "end");
            }
        }
        if (cols.size() > ErMetrics.MAX_ROWS) {
            double base = r.y() + ErMetrics.HEADER_HEIGHT + ErMetrics.MAX_ROWS * ErMetrics.ROW_HEIGHT + 13;
            text(sb, r.x() + ErMetrics.PADDING + ErMetrics.ICON_WIDTH - 8, base,
                    "… +" + (cols.size() - ErMetrics.MAX_ROWS), "#6e7781", null, null);
        }
        sb.append("</g>\n");
    }

    private static void marks(StringBuilder sb, ErGeometry.Marks m) {
        for (double[] l : m.lines()) {
            sb.append("<line x1=\"").append(num(l[0])).append("\" y1=\"").append(num(l[1])).append("\" x2=\"")
                    .append(num(l[2])).append("\" y2=\"").append(num(l[3])).append("\"/>\n");
        }
        for (double[] c : m.circles()) {
            sb.append("<circle cx=\"").append(num(c[0])).append("\" cy=\"").append(num(c[1])).append("\" r=\"")
                    .append(num(c[2])).append("\" fill=\"#ffffff\"/>\n");
        }
        for (double[] c : m.dots()) {
            sb.append("<circle cx=\"").append(num(c[0])).append("\" cy=\"").append(num(c[1])).append("\" r=\"")
                    .append(num(c[2])).append("\" fill=\"#6e7781\"/>\n");
        }
    }

    private static void rect(StringBuilder sb, double x, double y, double w, double h, String fill, String stroke,
            double radius) {
        sb.append("<rect x=\"").append(num(x)).append("\" y=\"").append(num(y)).append("\" width=\"").append(num(w))
                .append("\" height=\"").append(num(h)).append("\" rx=\"").append(num(radius)).append("\" fill=\"")
                .append(fill).append("\" stroke=\"").append(stroke).append("\"/>\n");
    }

    private static void text(StringBuilder sb, double x, double y, String s, String fill, String weight,
            String anchor) {
        sb.append("<text x=\"").append(num(x)).append("\" y=\"").append(num(y)).append("\" fill=\"").append(fill)
                .append('"');
        if (weight != null) {
            sb.append(" font-weight=\"").append(weight).append('"');
        }
        if (anchor != null) {
            sb.append(" text-anchor=\"").append(anchor).append('"');
        }
        sb.append('>').append(escape(s)).append("</text>\n");
    }

    /** L'altezza di una nota nell'SVG: 16 pixel per ogni riga di {@link #noteLines(ErNote)}. */
    static double noteHeight(ErNote n) {
        return 16 + 16 * noteLines(n).size();
    }

    /**
     * Le righe di una nota, a capo dentro il riquadro: SVG 1.1 non manda a capo
     * da solo. Si va a capo sugli spazi, e dentro una parola solo se da sola
     * non sta in una riga; i ritorni a capo scritti nella nota restano.
     */
    static List<String> noteLines(ErNote n) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : n.text().replace('\t', ' ').split("\\R", -1)) {
            wrap(paragraph, lines);
        }
        return lines;
    }

    private static void wrap(String text, List<String> lines) {
        int start = 0;
        int space = -1;
        double width = 0;
        int i = 0;
        while (i < text.length()) {
            int c = text.codePointAt(i);
            width += ErPdf.advance(c) * NOTE_FONT_SIZE / 1000;
            if (c == ' ') {
                space = i;
            } else if (width > NOTE_TEXT_WIDTH && i > start) {
                boolean atSpace = space > start && !text.substring(start, space).isBlank();
                int end = atSpace ? space : i;
                lines.add(text.substring(start, end).stripTrailing());
                start = atSpace ? space + 1 : i;
                space = -1;
                width = 0;
                i = start;
                continue;
            }
            i += Character.charCount(c);
        }
        lines.add(text.substring(start).stripTrailing());
    }

    static String first(List<String> list) {
        return list.isEmpty() ? null : list.getFirst();
    }

    /** Un numero con al più due decimali, sempre col punto. */
    static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return Long.toString((long) v);
        }
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** Escape XML per testo e attributi; toglie i caratteri non ammessi in XML 1.0. */
    static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
