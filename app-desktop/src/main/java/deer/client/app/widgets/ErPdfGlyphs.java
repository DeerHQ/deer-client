package deer.client.app.widgets;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.nio.charset.StandardCharsets;
import java.text.AttributedString;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * I testi che Helvetica in WinAnsi non sa scrivere: si disegnano con i
 * font del computer e stanno nel PDF come tracciati, in font di tipo 3. Ogni
 * pezzo di testo è un «carattere» solo, con le lettere già composte come vuole
 * la sua scrittura, e una mappa verso Unicode: così si vede uguale ovunque, si
 * seleziona e si copia, e nessun file di font entra nel PDF.
 */
final class ErPdfGlyphs {
    /** Un pezzo di testo già messo in un font: il suo codice e quanto è largo, in millesimi di em. */
    record Piece(int font, int code, double advance) {}

    /** I codici di un font di tipo 3 sono di un byte. */
    private static final int PER_FONT = 255;
    /** La mappa verso Unicode ammette al massimo 512 byte per codice. */
    private static final int MAX_CHARS = 100;
    private static final int EM = 1000;
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);

    private record Key(String text, boolean bold) {}

    private record Glyph(String text, String program, double advance, Rectangle2D box) {}

    private final Map<Key, Integer> known = new HashMap<>();
    private final List<Glyph> glyphs = new ArrayList<>();
    private final Map<Integer, Font> fallbacks = new HashMap<>();
    private final Set<Integer> missing = new TreeSet<>();
    private List<Font> installed;

    /** I pezzi che, uno dopo l'altro, scrivono il testo. */
    List<Piece> pieces(String text, boolean bold) {
        List<Piece> out = new ArrayList<>();
        for (String part : split(text)) {
            Integer index = known.get(new Key(part, bold));
            if (index == null) {
                index = glyphs.size();
                glyphs.add(draw(part, bold));
                known.put(new Key(part, bold), index);
            }
            out.add(new Piece(index / PER_FONT, index % PER_FONT + 1, glyphs.get(index).advance()));
        }
        return out;
    }

    /** I caratteri che nessun font del computer sa disegnare. */
    Set<Integer> missing() {
        return missing;
    }

    /** Quanti font di tipo 3 servono. */
    int fonts() {
        return (glyphs.size() + PER_FONT - 1) / PER_FONT;
    }

    /** I «caratteri» di un font, in ordine: il primo ha il codice 1. */
    private List<Glyph> of(int font) {
        return glyphs.subList(font * PER_FONT, Math.min(glyphs.size(), (font + 1) * PER_FONT));
    }

    /** Le istruzioni di disegno di ogni «carattere» di un font. */
    List<String> programs(int font) {
        return of(font).stream().map(Glyph::program).toList();
    }

    /**
     * Il dizionario del font.
     *
     * @param firstProgram il numero dell'oggetto con il primo disegno; gli altri seguono
     * @param toUnicode il numero dell'oggetto con la mappa verso Unicode
     */
    String dictionary(int font, int firstProgram, int toUnicode) {
        List<Glyph> list = of(font);
        StringBuilder procs = new StringBuilder();
        StringBuilder names = new StringBuilder();
        StringBuilder widths = new StringBuilder();
        // Il riquadro contiene ogni disegno e una riga normale: da lì i lettori capiscono dove finisce una riga.
        Rectangle2D box = new Rectangle2D.Double(0, -EM, EM, 1.25 * EM);
        for (int i = 0; i < list.size(); i++) {
            if (!list.get(i).box().isEmpty()) {
                box = box.createUnion(list.get(i).box());
            }
            procs.append(" /g").append(i + 1).append(' ').append(firstProgram + i).append(" 0 R");
            names.append(" /g").append(i + 1);
            widths.append(' ').append(ErSvg.num(list.get(i).advance()));
        }
        return "<< /Type /Font /Subtype /Type3 /FontBBox [" + (long) Math.floor(box.getMinX()) + " "
                + (long) Math.floor(-box.getMaxY()) + " " + (long) Math.ceil(box.getMaxX()) + " "
                + (long) Math.ceil(-box.getMinY()) + "] /FontMatrix [0.001 0 0 0.001 0 0]"
                + " /Resources << >> /FirstChar 1 /LastChar " + list.size() + " /Widths [" + widths + " ]"
                + " /CharProcs <<" + procs + " >> /Encoding << /Type /Encoding /Differences [1" + names + "] >>"
                + " /ToUnicode " + toUnicode + " 0 R >>";
    }

    /** La mappa dai codici di un font al loro testo. */
    String toUnicode(int font) {
        List<Glyph> list = of(font);
        StringBuilder sb = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
                + "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n"
                + "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n"
                + "1 begincodespacerange\n<00> <FF>\nendcodespacerange\n");
        for (int from = 0; from < list.size(); from += 100) {
            int to = Math.min(list.size(), from + 100);
            sb.append(to - from).append(" beginbfchar\n");
            for (int i = from; i < to; i++) {
                sb.append(String.format(Locale.ROOT, "<%02X> <", i + 1));
                for (byte b : list.get(i).text().getBytes(StandardCharsets.UTF_16BE)) {
                    sb.append(String.format(Locale.ROOT, "%02X", b & 0xff));
                }
                sb.append(">\n");
            }
            sb.append("endbfchar\n");
        }
        return sb.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n").toString();
    }

    /** Un testo troppo lungo per un codice si divide tra un carattere e l'altro, mai dentro. */
    private static List<String> split(String text) {
        if (text.length() <= MAX_CHARS) {
            return List.of(text);
        }
        List<String> out = new ArrayList<>();
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(text);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + MAX_CHARS);
            if (end < text.length() && !characters.isBoundary(end)) {
                int before = characters.preceding(end);
                // Un «carattere» più lungo del limite: si taglia, ma non tra due surrogati.
                end = before > start ? before
                        : Character.isLowSurrogate(text.charAt(end)) ? end - 1 : end;
            }
            out.add(text.substring(start, end));
            start = end;
        }
        return out;
    }

    /** Compone il testo, anche da destra a sinistra, con il primo font che sa scrivere ogni carattere. */
    private Glyph draw(String text, boolean bold) {
        AttributedString styled = new AttributedString(text);
        Font font = null;
        for (int i = 0; i < text.length();) {
            int c = text.codePointAt(i);
            int next = i + Character.charCount(c);
            // Un segno che si combina resta nel font della lettera prima, se lo sa scrivere.
            if (font == null || !combining(c) || !font.canDisplay(c)) {
                font = fontFor(c);
            }
            styled.addAttribute(TextAttribute.FONT, font.deriveFont(bold ? Font.BOLD : Font.PLAIN, EM), i, next);
            i = next;
        }
        TextLayout layout = new TextLayout(styled.getIterator(), CONTEXT);
        StringBuilder path = new StringBuilder();
        Shape shape = layout.getOutline(null);
        outline(shape, path);
        double advance = layout.getAdvance();
        return new Glyph(text, ErSvg.num(advance) + " 0 d0\n" + path, advance, shape.getBounds2D());
    }

    private static boolean combining(int c) {
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK || type == Character.FORMAT;
    }

    /** Il tracciato con y verso l'alto, come nei font. */
    private static void outline(Shape shape, StringBuilder out) {
        PathIterator p = shape.getPathIterator(AffineTransform.getScaleInstance(1, -1));
        double[] c = new double[6];
        double x = 0;
        double y = 0;
        double startX = 0;
        double startY = 0;
        boolean any = false;
        for (; !p.isDone(); p.next()) {
            any = true;
            switch (p.currentSegment(c)) {
                case PathIterator.SEG_MOVETO -> {
                    point(out, c[0], c[1]).append("m\n");
                    startX = x = c[0];
                    startY = y = c[1];
                }
                case PathIterator.SEG_LINETO -> {
                    point(out, c[0], c[1]).append("l\n");
                    x = c[0];
                    y = c[1];
                }
                case PathIterator.SEG_QUADTO -> {
                    point(out, x + 2.0 / 3 * (c[0] - x), y + 2.0 / 3 * (c[1] - y));
                    point(out, c[2] + 2.0 / 3 * (c[0] - c[2]), c[3] + 2.0 / 3 * (c[1] - c[3]));
                    point(out, c[2], c[3]).append("c\n");
                    x = c[2];
                    y = c[3];
                }
                case PathIterator.SEG_CUBICTO -> {
                    point(out, c[0], c[1]);
                    point(out, c[2], c[3]);
                    point(out, c[4], c[5]).append("c\n");
                    x = c[4];
                    y = c[5];
                }
                default -> {
                    out.append("h\n");
                    x = startX;
                    y = startY;
                }
            }
        }
        if (any) {
            out.append(shape.getPathIterator(null).getWindingRule() == PathIterator.WIND_EVEN_ODD ? "f*\n" : "f\n");
        }
    }

    private static StringBuilder point(StringBuilder out, double x, double y) {
        return out.append(ErSvg.num(x)).append(' ').append(ErSvg.num(y)).append(' ');
    }

    private Font fontFor(int c) {
        return fallbacks.computeIfAbsent(c, k -> {
            Font sans = new Font(Font.SANS_SERIF, Font.PLAIN, 1);
            if (sans.canDisplay(k) || Character.getType(k) == Character.FORMAT) {
                return sans;
            }
            if (installed == null) {
                installed = List.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts());
            }
            for (Font f : installed) {
                if (f.canDisplay(k)) {
                    return f;
                }
            }
            missing.add(k);
            return sans;
        });
    }
}
