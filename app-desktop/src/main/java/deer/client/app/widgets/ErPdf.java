package deer.client.app.widgets;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * L'esportazione PDF del diagramma ER, senza librerie: legge l'SVG di
 * {@link ErSvg} (rettangoli, tracciati con {@code M L H V C Q Z}, linee,
 * cerchi e testi) e lo riscrive come grafica vettoriale PDF 1.4 su una pagina
 * grande quanto il diagramma. I testi usano Helvetica e Helvetica-Bold, i
 * font standard che ogni lettore PDF ha, con la codifica WinAnsi: le lettere
 * accentate delle lingue dell'interfaccia ci sono; i simboli della chiave
 * primaria e della chiave esterna diventano piccole figure; un testo con altri
 * caratteri si disegna con i font del computer ({@link ErPdfGlyphs}).
 */
public final class ErPdf {
    private static final Charset WIN_ANSI = Charset.forName("windows-1252");

    /** Larghezze di Helvetica per i caratteri da 32 a 126, in millesimi di em (AFM di Adobe). */
    private static final int[] HELVETICA = {
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};

    /** Larghezze di Helvetica-Bold per i caratteri da 32 a 126. */
    private static final int[] HELVETICA_BOLD = {
        278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
        975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
        333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
        611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584};

    private ErPdf() {}

    /** Il PDF del diagramma corrente, con le posizioni e la notazione della vista. */
    public static byte[] of(ErDiagramView view) {
        return fromSvg(view.toSvg());
    }

    /**
     * Un PDF pronto da scrivere.
     *
     * @param bytes il contenuto del file
     * @param missing i caratteri che nessun font del computer sa disegnare, separati
     *     da uno spazio: nel PDF si vedono come riquadri. Vuoto se si vede tutto
     */
    public record Result(byte[] bytes, String missing) {}

    /**
     * Converte l'SVG scritto da {@link ErSvg} in un PDF di una pagina.
     *
     * @throws IllegalArgumentException se il testo non è un SVG leggibile
     */
    public static byte[] fromSvg(String svg) {
        return convert(svg).bytes();
    }

    /** Come {@link #fromSvg}, e dice anche che cosa nel disegno non si leggerà. */
    public static Result convert(String svg) {
        Element root = parse(svg);
        double[] box = viewBox(root);
        Canvas canvas = new Canvas();
        // Da qui in poi si disegna con le coordinate dell'SVG: origine in alto e y verso il basso.
        canvas.op(num(1) + " 0 0 -1 " + num(-box[0]) + " " + num(box[1] + box[3]) + " cm");
        Style base = new Style("#000000", null, 1, null, 12, false, "start").with(root);
        walk(root, base, canvas);
        String missing = canvas.glyphs.missing().stream().map(Character::toString)
                .collect(java.util.stream.Collectors.joining(" "));
        return new Result(document(canvas, box[2], box[3]), missing);
    }

    // ------------------------------------------------------------------ lettura dell'SVG

    private static Element parse(String svg) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            f.setExpandEntityReferences(false);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
            return doc.getDocumentElement();
        } catch (Exception e) {
            throw new IllegalArgumentException("SVG non leggibile: " + e.getMessage(), e);
        }
    }

    private static double[] viewBox(Element svg) {
        String vb = svg.getAttribute("viewBox");
        if (!vb.isBlank()) {
            String[] p = vb.strip().split("[\\s,]+");
            if (p.length == 4) {
                return new double[] {d(p[0]), d(p[1]), Math.max(1, d(p[2])), Math.max(1, d(p[3]))};
            }
        }
        return new double[] {0, 0, Math.max(1, d(svg.getAttribute("width"))), Math.max(1, d(svg.getAttribute("height")))};
    }

    /** Lo stile che un elemento eredita dai genitori, come in SVG. */
    private record Style(String fill, String stroke, double strokeWidth, String dash, double fontSize, boolean bold,
            String anchor) {
        Style with(Element e) {
            return new Style(attr(e, "fill", fill), attr(e, "stroke", stroke),
                    e.hasAttribute("stroke-width") ? d(e.getAttribute("stroke-width")) : strokeWidth,
                    attr(e, "stroke-dasharray", dash),
                    e.hasAttribute("font-size") ? d(e.getAttribute("font-size")) : fontSize,
                    e.hasAttribute("font-weight") ? e.getAttribute("font-weight").equals("bold") : bold,
                    attr(e, "text-anchor", anchor));
        }

        private static String attr(Element e, String name, String inherited) {
            return e.hasAttribute(name) ? e.getAttribute(name) : inherited;
        }
    }

    private static void walk(Element parent, Style style, Canvas canvas) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e)) {
                continue;
            }
            Style s = style.with(e);
            switch (e.getTagName()) {
                case "g" -> walk(e, s, canvas);
                case "rect" -> rect(e, s, canvas);
                case "path" -> path(e.getAttribute("d"), s, canvas);
                case "line" -> {
                    canvas.op(num(d(e.getAttribute("x1"))) + " " + num(d(e.getAttribute("y1"))) + " m "
                            + num(d(e.getAttribute("x2"))) + " " + num(d(e.getAttribute("y2"))) + " l");
                    paint(new Style("none", s.stroke(), s.strokeWidth(), s.dash(), s.fontSize(), s.bold(),
                            s.anchor()), canvas);
                }
                case "circle" -> {
                    circle(d(e.getAttribute("cx")), d(e.getAttribute("cy")), d(e.getAttribute("r")), canvas);
                    paint(s, canvas);
                }
                case "text" -> text(e, s, canvas);
                default -> { }
            }
        }
    }

    private static void rect(Element e, Style s, Canvas canvas) {
        double x = d(e.getAttribute("x"));
        double y = d(e.getAttribute("y"));
        double w = d(e.getAttribute("width"));
        double h = d(e.getAttribute("height"));
        double r = Math.min(Math.min(w, h) / 2, e.hasAttribute("rx") ? d(e.getAttribute("rx")) : 0);
        if (r <= 0) {
            canvas.op(num(x) + " " + num(y) + " " + num(w) + " " + num(h) + " re");
        } else {
            double k = r * 0.5523;
            canvas.op(num(x + r) + " " + num(y) + " m");
            canvas.op(num(x + w - r) + " " + num(y) + " l");
            canvas.op(num(x + w - r + k) + " " + num(y) + " " + num(x + w) + " " + num(y + r - k) + " "
                    + num(x + w) + " " + num(y + r) + " c");
            canvas.op(num(x + w) + " " + num(y + h - r) + " l");
            canvas.op(num(x + w) + " " + num(y + h - r + k) + " " + num(x + w - r + k) + " " + num(y + h) + " "
                    + num(x + w - r) + " " + num(y + h) + " c");
            canvas.op(num(x + r) + " " + num(y + h) + " l");
            canvas.op(num(x + r - k) + " " + num(y + h) + " " + num(x) + " " + num(y + h - r + k) + " "
                    + num(x) + " " + num(y + h - r) + " c");
            canvas.op(num(x) + " " + num(y + r) + " l");
            canvas.op(num(x) + " " + num(y + r - k) + " " + num(x + r - k) + " " + num(y) + " " + num(x + r) + " "
                    + num(y) + " c h");
        }
        paint(s, canvas);
    }

    /** Un tracciato con comandi assoluti {@code M L H V C Q Z}. */
    static void path(String d, Style s, Canvas canvas) {
        List<String> tokens = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[MLHVCQZmlhvcqz]|-?\\d*\\.?\\d+(?:[eE][-+]?\\d+)?")
                .matcher(d);
        while (m.find()) {
            tokens.add(m.group());
        }
        double cx = 0;
        double cy = 0;
        char cmd = 'M';
        int i = 0;
        StringBuilder ops = new StringBuilder();
        while (i < tokens.size()) {
            String t = tokens.get(i);
            if (Character.isLetter(t.charAt(0))) {
                cmd = Character.toUpperCase(t.charAt(0));
                i++;
                if (cmd == 'Z') {
                    ops.append("h ");
                    continue;
                }
            }
            switch (cmd) {
                case 'M', 'L' -> {
                    cx = d(tokens.get(i++));
                    cy = d(tokens.get(i++));
                    ops.append(num(cx)).append(' ').append(num(cy)).append(cmd == 'M' ? " m " : " l ");
                    cmd = 'L';
                }
                case 'H' -> {
                    cx = d(tokens.get(i++));
                    ops.append(num(cx)).append(' ').append(num(cy)).append(" l ");
                }
                case 'V' -> {
                    cy = d(tokens.get(i++));
                    ops.append(num(cx)).append(' ').append(num(cy)).append(" l ");
                }
                case 'C' -> {
                    double x1 = d(tokens.get(i++));
                    double y1 = d(tokens.get(i++));
                    double x2 = d(tokens.get(i++));
                    double y2 = d(tokens.get(i++));
                    cx = d(tokens.get(i++));
                    cy = d(tokens.get(i++));
                    ops.append(num(x1)).append(' ').append(num(y1)).append(' ').append(num(x2)).append(' ')
                            .append(num(y2)).append(' ').append(num(cx)).append(' ').append(num(cy)).append(" c ");
                }
                case 'Q' -> {
                    double qx = d(tokens.get(i++));
                    double qy = d(tokens.get(i++));
                    double x = d(tokens.get(i++));
                    double y = d(tokens.get(i++));
                    // Una quadratica è una cubica con i punti di controllo a due terzi.
                    ops.append(num(cx + 2.0 / 3 * (qx - cx))).append(' ').append(num(cy + 2.0 / 3 * (qy - cy)))
                            .append(' ').append(num(x + 2.0 / 3 * (qx - x))).append(' ')
                            .append(num(y + 2.0 / 3 * (qy - y))).append(' ').append(num(x)).append(' ')
                            .append(num(y)).append(" c ");
                    cx = x;
                    cy = y;
                }
                default -> i++;
            }
        }
        if (!ops.isEmpty()) {
            canvas.op(ops.toString().strip());
            paint(s, canvas);
        }
    }

    private static void circle(double x, double y, double r, Canvas canvas) {
        double k = r * 0.5523;
        canvas.op(num(x + r) + " " + num(y) + " m "
                + num(x + r) + " " + num(y + k) + " " + num(x + k) + " " + num(y + r) + " " + num(x) + " "
                + num(y + r) + " c "
                + num(x - k) + " " + num(y + r) + " " + num(x - r) + " " + num(y + k) + " " + num(x - r) + " "
                + num(y) + " c "
                + num(x - r) + " " + num(y - k) + " " + num(x - k) + " " + num(y - r) + " " + num(x) + " "
                + num(y - r) + " c "
                + num(x + k) + " " + num(y - r) + " " + num(x + r) + " " + num(y - k) + " " + num(x + r) + " "
                + num(y) + " c h");
    }

    /** Riempie e traccia il tracciato corrente secondo lo stile. */
    private static void paint(Style s, Canvas canvas) {
        double[] fill = color(s.fill());
        double[] stroke = color(s.stroke());
        if (fill == null && stroke == null) {
            canvas.op("n");
            return;
        }
        canvas.op("q");
        if (fill != null) {
            canvas.op(num(fill[0]) + " " + num(fill[1]) + " " + num(fill[2]) + " rg");
        }
        if (stroke != null) {
            canvas.op(num(stroke[0]) + " " + num(stroke[1]) + " " + num(stroke[2]) + " RG " + num(s.strokeWidth())
                    + " w");
            if (s.dash() != null && !s.dash().isBlank() && !s.dash().equals("none")) {
                canvas.op("[" + String.join(" ", s.dash().strip().split("[\\s,]+")) + "] 0 d");
            }
        }
        canvas.op(fill != null && stroke != null ? "B" : fill != null ? "f" : "S");
        canvas.op("Q");
    }

    private static void text(Element e, Style s, Canvas canvas) {
        String content = e.getTextContent();
        if (content == null || content.isEmpty()) {
            return;
        }
        double x = d(e.getAttribute("x"));
        double y = d(e.getAttribute("y"));
        double[] fill = color(s.fill());
        if (fill == null) {
            return;
        }
        String rgb = num(fill[0]) + " " + num(fill[1]) + " " + num(fill[2]);
        double size = s.fontSize();
        // I simboli delle chiavi, che Helvetica non ha, si disegnano.
        if (content.equals("◆")) {
            double c = x + size * 0.35;
            double m = y - size * 0.35;
            double r = size * 0.3;
            canvas.op("q " + rgb + " rg " + num(c) + " " + num(m - r) + " m " + num(c + r) + " " + num(m) + " l "
                    + num(c) + " " + num(m + r) + " l " + num(c - r) + " " + num(m) + " l h f Q");
            return;
        }
        if (content.equals("↗")) {
            double x0 = x + size * 0.1;
            double y0 = y - size * 0.05;
            double x1 = x + size * 0.65;
            double y1 = y - size * 0.6;
            canvas.op("q " + rgb + " RG 1 w " + num(x0) + " " + num(y0) + " m " + num(x1) + " " + num(y1) + " l "
                    + num(x1 - size * 0.35) + " " + num(y1) + " m " + num(x1) + " " + num(y1) + " l " + num(x1) + " "
                    + num(y1 + size * 0.35) + " l S Q");
            return;
        }
        byte[] bytes = encode(content);
        List<ErPdfGlyphs.Piece> pieces = bytes == null ? canvas.glyphs.pieces(content, s.bold()) : List.of();
        double width = (bytes == null ? pieces.stream().mapToDouble(ErPdfGlyphs.Piece::advance).sum()
                : width(bytes, s.bold())) * size / 1000;
        if ("end".equals(s.anchor())) {
            x -= width;
        } else if ("middle".equals(s.anchor())) {
            x -= width / 2;
        }
        if (bytes == null) {
            canvas.op("BT " + rgb + " rg 1 0 0 -1 " + num(x) + " " + num(y) + " Tm");
            for (ErPdfGlyphs.Piece p : pieces) {
                canvas.op("/T" + p.font() + " " + num(size) + " Tf <" + String.format(Locale.ROOT, "%02X", p.code())
                        + "> Tj");
            }
            canvas.op("ET");
            return;
        }
        canvas.op("BT " + rgb + " rg /" + (s.bold() ? "F2" : "F1") + " " + num(size) + " Tf 1 0 0 -1 " + num(x)
                + " " + num(y) + " Tm");
        canvas.string(bytes);
        canvas.op(" Tj ET");
    }

    /** Il testo nella codifica WinAnsi, o {@code null} se ha un carattere che lì non c'è. */
    static byte[] encode(String text) {
        CharsetEncoder encoder = WIN_ANSI.newEncoder();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 32 && c < 127) {
                out.write(c);
            } else if (encoder.canEncode(c)) {
                out.writeBytes(String.valueOf(c).getBytes(WIN_ANSI));
            } else {
                return null;
            }
        }
        return out.toByteArray();
    }

    private static double width(byte[] text, boolean bold) {
        int[] table = bold ? HELVETICA_BOLD : HELVETICA;
        double w = 0;
        for (byte b : text) {
            int c = b & 0xff;
            w += c >= 32 && c <= 126 ? table[c - 32] : 556;
        }
        return w;
    }

    /**
     * La larghezza di un carattere in Helvetica, in millesimi di em; fuori
     * dall'ASCII è una stima per eccesso, che basta per andare a capo.
     */
    static int advance(int codePoint) {
        if (codePoint >= 32 && codePoint <= 126) {
            return HELVETICA[codePoint - 32];
        }
        if (codePoint >= 0x2000) {
            return 1000;
        }
        return Character.isUpperCase(codePoint) ? 778 : 611;
    }

    private static double[] color(String value) {
        if (value == null || value.isBlank() || value.equals("none") || value.equals("transparent")) {
            return null;
        }
        String v = value.strip();
        if (v.startsWith("#") && v.length() == 4) {
            v = "#" + v.charAt(1) + v.charAt(1) + v.charAt(2) + v.charAt(2) + v.charAt(3) + v.charAt(3);
        }
        if (v.startsWith("#") && v.length() == 7) {
            int rgb = Integer.parseInt(v.substring(1), 16);
            return new double[] {(rgb >> 16 & 0xff) / 255.0, (rgb >> 8 & 0xff) / 255.0, (rgb & 0xff) / 255.0};
        }
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "white" -> new double[] {1, 1, 1};
            default -> new double[] {0, 0, 0};
        };
    }

    // ------------------------------------------------------------------ scrittura del PDF

    /** Il contenuto della pagina, in byte: operatori in ASCII e stringhe in WinAnsi. */
    static final class Canvas {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        /** I testi che non stanno in WinAnsi. */
        private final ErPdfGlyphs glyphs = new ErPdfGlyphs();

        void op(String s) {
            out.writeBytes(s.getBytes(StandardCharsets.US_ASCII));
            out.write('\n');
        }

        /** Una stringa PDF tra parentesi, con l'escape di parentesi e barre rovesciate. */
        void string(byte[] text) {
            out.write('(');
            for (byte b : text) {
                if (b == '(' || b == ')' || b == '\\') {
                    out.write('\\');
                }
                out.write(b);
            }
            out.write(')');
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }

    private static byte[] document(Canvas canvas, double width, double height) {
        ErPdfGlyphs glyphs = canvas.glyphs;
        // Dopo i sette oggetti fissi, per ogni font di tipo 3: il dizionario, la mappa e i disegni.
        List<byte[]> extra = new ArrayList<>();
        StringBuilder fonts = new StringBuilder();
        for (int f = 0; f < glyphs.fonts(); f++) {
            int number = 8 + extra.size();
            fonts.append(" /T").append(f).append(' ').append(number).append(" 0 R");
            extra.add(glyphs.dictionary(f, number + 2, number + 1).getBytes(StandardCharsets.US_ASCII));
            extra.add(stream(glyphs.toUnicode(f).getBytes(StandardCharsets.US_ASCII)));
            for (String program : glyphs.programs(f)) {
                extra.add(stream(program.getBytes(StandardCharsets.US_ASCII)));
            }
        }
        List<byte[]> objects = new ArrayList<>();
        objects.add(bytes("<< /Type /Catalog /Pages 2 0 R >>"));
        objects.add(bytes("<< /Type /Pages /Kids [3 0 R] /Count 1 >>"));
        objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + num(width) + " " + num(height) + "]"
                + " /Resources << /Font << /F1 5 0 R /F2 6 0 R" + fonts + " >> >> /Contents 4 0 R >>"));
        objects.add(stream(canvas.bytes()));
        objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"));
        objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"));
        objects.add(bytes("<< /Producer (Deer Client) >>"));
        objects.addAll(extra);

        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        ascii(pdf, "%PDF-1.4\n%âãÏÓ\n");
        int size = objects.size() + 1;
        StringBuilder xref = new StringBuilder("xref\n0 " + size + "\n0000000000 65535 f \n");
        for (int i = 1; i < size; i++) {
            xref.append(String.format(Locale.ROOT, "%010d 00000 n \n", pdf.size()));
            ascii(pdf, i + " 0 obj\n");
            pdf.writeBytes(objects.get(i - 1));
            ascii(pdf, "\nendobj\n");
        }
        int start = pdf.size();
        ascii(pdf, xref + "trailer\n<< /Size " + size + " /Root 1 0 R /Info 7 0 R >>\nstartxref\n" + start
                + "\n%%EOF\n");
        return pdf.toByteArray();
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    /** Uno stream compresso, con il suo dizionario. */
    private static byte[] stream(byte[] content) {
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(z, new Deflater(Deflater.BEST_COMPRESSION))) {
            deflate.write(content);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ascii(out, "<< /Length " + z.size() + " /Filter /FlateDecode >>\nstream\n");
        out.writeBytes(z.toByteArray());
        ascii(out, "\nendstream");
        return out.toByteArray();
    }

    private static void ascii(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static double d(String s) {
        if (s == null || s.isBlank()) {
            return 0;
        }
        try {
            return Double.parseDouble(s.strip().replace("px", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String num(double v) {
        return ErSvg.num(v);
    }
}
