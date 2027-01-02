package deer.client.app.print;

import java.awt.font.FontRenderContext;
import java.awt.geom.PathIterator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Le pagine di un PDF su cui si scrive. Le lettere latine usano Courier, che
 * ogni lettore ha; gli altri caratteri si disegnano con i contorni dei font
 * del computer, così si leggono senza incorporare niente.
 */
final class Paper implements AutoCloseable {
    private static final Charset WIN_ANSI = Charset.forName("windows-1252");
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);

    final PDDocument document = new PDDocument();
    private final PDFont regular = new PDType1Font(Standard14Fonts.FontName.COURIER);
    private final PDFont bold = new PDType1Font(Standard14Fonts.FontName.COURIER_BOLD);
    private PDPageContentStream content;

    /** Aggiunge una pagina e vi scrive da qui in poi. */
    void newPage(float width, float height) {
        try {
            if (content != null) {
                content.close();
            }
            PDPage page = new PDPage(new PDRectangle(width, height));
            document.addPage(page);
            content = new PDPageContentStream(document, page);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    PDPageContentStream content() {
        return content;
    }

    private static boolean latin(int c) {
        return c >= 32 && c != 127 && (c < 128 || c > 159) && WIN_ANSI.newEncoder().canEncode((char) c)
                && c < 0x10000 || c == '€' || c == '…' || c == '’' || c == '“' || c == '”' || c == '–' || c == '—';
    }

    /** Scrive il testo dal punto (x, y), coordinate del PDF, e restituisce dove finisce. */
    float text(float x, float y, String text, float size, boolean strong, java.awt.Color color) {
        try {
            content.setNonStrokingColor(color);
            int from = 0;
            while (from < text.length()) {
                boolean plain = latin(text.codePointAt(from));
                int to = from;
                while (to < text.length() && latin(text.codePointAt(to)) == plain) {
                    to += Character.charCount(text.codePointAt(to));
                }
                String run = text.substring(from, to);
                if (plain) {
                    content.beginText();
                    content.setFont(strong ? bold : regular, size);
                    content.newLineAtOffset(x, y);
                    content.showText(run);
                    content.endText();
                    x += run.length() * size * 0.6f;
                } else {
                    x = outline(x, y, run, size, strong);
                }
                from = to;
            }
            return x;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static java.awt.font.GlyphVector glyphs(String run, float size, boolean strong) {
        java.awt.Font font = new java.awt.Font(java.awt.Font.MONOSPACED,
                strong ? java.awt.Font.BOLD : java.awt.Font.PLAIN, 1).deriveFont(size);
        char[] chars = run.replaceAll("\\p{Cc}", " ").toCharArray();
        return font.layoutGlyphVector(CONTEXT, chars, 0, chars.length, java.awt.Font.LAYOUT_LEFT_TO_RIGHT);
    }

    private float outline(float x, float y, String run, float size, boolean strong) throws IOException {
        var vector = glyphs(run, size, strong);
        float[] p = new float[6];
        float lastX = 0;
        float lastY = 0;
        boolean drawn = false;
        for (PathIterator i = vector.getOutline().getPathIterator(null); !i.isDone(); i.next()) {
            int type = i.currentSegment(p);
            drawn = true;
            switch (type) {
                case PathIterator.SEG_MOVETO -> content.moveTo(x + p[0], y - p[1]);
                case PathIterator.SEG_LINETO -> content.lineTo(x + p[0], y - p[1]);
                case PathIterator.SEG_CUBICTO -> content.curveTo(x + p[0], y - p[1], x + p[2], y - p[3], x + p[4],
                        y - p[5]);
                case PathIterator.SEG_QUADTO -> content.curveTo(x + lastX + 2 * (p[0] - lastX) / 3,
                        y - lastY - 2 * (p[1] - lastY) / 3, x + p[2] + 2 * (p[0] - p[2]) / 3,
                        y - p[3] - 2 * (p[1] - p[3]) / 3, x + p[2], y - p[3]);
                default -> content.closePath();
            }
            if (type != PathIterator.SEG_CLOSE) {
                int last = type == PathIterator.SEG_CUBICTO ? 4 : type == PathIterator.SEG_QUADTO ? 2 : 0;
                lastX = p[last];
                lastY = p[last + 1];
            }
        }
        if (drawn) {
            content.fill();
        }
        return x + (float) vector.getLogicalBounds().getWidth();
    }

    /** La larghezza che il testo occuperà. */
    static float width(String text, float size, boolean strong) {
        if (text.codePoints().allMatch(Paper::latin)) {
            return text.length() * size * 0.6f;
        }
        float total = 0;
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            String one = text.substring(i, i + Character.charCount(text.codePointAt(i)));
            total += latin(text.codePointAt(i)) ? size * 0.6f
                    : (float) glyphs(one, size, strong).getLogicalBounds().getWidth();
        }
        return total;
    }

    /** Il più lungo inizio del testo che sta nella larghezza: almeno un carattere. */
    static int fitting(String text, float available, float size) {
        float used = 0;
        int i = 0;
        while (i < text.length()) {
            int next = i + Character.charCount(text.codePointAt(i));
            used += width(text.substring(i, next), size, false);
            if (used > available + 0.01f && i > 0) {
                break;
            }
            i = next;
        }
        return i;
    }

    /** Le pagine scelte, come file. */
    byte[] toBytes(String pages) {
        try {
            if (content != null) {
                content.close();
                content = null;
            }
            List<Integer> keep = PrintOptions.range(pages, document.getNumberOfPages());
            for (int i = document.getNumberOfPages() - 1; i >= 0; i--) {
                if (!keep.contains(i)) {
                    document.removePage(i);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        try {
            if (content != null) {
                content.close();
            }
            document.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
