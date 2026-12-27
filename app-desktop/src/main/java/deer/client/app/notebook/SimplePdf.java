package deer.client.app.notebook;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;

/**
 * Un PDF semplice scritto a mano, senza librerie: pagine A4, testo con i
 * quattro caratteri standard del PDF (Helvetica, Helvetica grassetto e
 * corsivo, Courier) in codifica WinAnsi, righe, rettangoli e immagini RGB
 * compresse con Deflate. Il testo va a capo da solo e le pagine si
 * aggiungono quando la pagina è piena. Basta per l'export di un notebook:
 * non incorpora caratteri, quindi i caratteri fuori da WinAnsi diventano
 * {@code ?}.
 */
public final class SimplePdf {
    /** I caratteri disponibili. */
    public enum Font {
        REGULAR("Helvetica"), BOLD("Helvetica-Bold"), ITALIC("Helvetica-Oblique"), MONO("Courier"),
        MONO_BOLD("Courier-Bold");

        final String base;

        Font(String base) {
            this.base = base;
        }

        boolean mono() {
            return this == MONO || this == MONO_BOLD;
        }
    }

    /** Larghezza della pagina A4, in punti. */
    public static final double WIDTH = 595;
    /** Altezza della pagina A4, in punti. */
    public static final double HEIGHT = 842;
    /** Il margine. */
    public static final double MARGIN = 50;

    /** Larghezze di Helvetica (millesimi) per i caratteri da 32 a 126. */
    private static final int[] HELVETICA = {278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333,
        278, 278, 556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667,
        722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944,
        667, 667, 611, 278, 278, 278, 469, 556, 333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222,
        833, 556, 556, 556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};

    private static final Charset WIN_ANSI = Charset.forName("windows-1252");

    private record Image(int width, int height, byte[] deflated) {}

    private final List<StringBuilder> pages = new ArrayList<>();
    private final List<List<Integer>> pageImages = new ArrayList<>();
    private final List<Image> images = new ArrayList<>();
    private StringBuilder page;
    private double y;

    /** Un documento con una pagina vuota. */
    public SimplePdf() {
        newPage();
    }

    /** Comincia una pagina nuova. */
    public void newPage() {
        page = new StringBuilder();
        pages.add(page);
        pageImages.add(new ArrayList<>());
        y = HEIGHT - MARGIN;
    }

    /** Lo spazio che resta in verticale nella pagina. */
    public double remaining() {
        return y - MARGIN;
    }

    /** La larghezza utile della pagina. */
    public static double contentWidth() {
        return WIDTH - 2 * MARGIN;
    }

    /** Lascia {@code points} di spazio verticale. */
    public void space(double points) {
        y -= points;
        if (y < MARGIN) {
            newPage();
        }
    }

    private void ensure(double height) {
        if (y - height < MARGIN && y < HEIGHT - MARGIN) {
            newPage();
        }
    }

    /** La larghezza di un testo, in punti. */
    public static double width(String text, Font font, double size) {
        if (font.mono()) {
            return text.length() * 0.6 * size;
        }
        double w = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            w += c >= 32 && c <= 126 ? HELVETICA[c - 32] : 556;
        }
        return w / 1000.0 * size * (font == Font.BOLD ? 1.07 : 1.0);
    }

    /**
     * Un paragrafo che va a capo nella larghezza utile.
     *
     * @param indent rientro a sinistra, in punti
     */
    public void paragraph(String text, Font font, double size, double indent) {
        double max = contentWidth() - indent;
        double leading = size * 1.35;
        for (String raw : text.split("\n", -1)) {
            for (String line : wrap(raw, font, size, max)) {
                ensure(leading);
                y -= leading;
                text(MARGIN + indent, y + size * 0.25, line, font, size);
            }
        }
    }

    /** Le righe di un testo nella larghezza data, spezzate sugli spazi (o in mezzo a una parola troppo lunga). */
    static List<String> wrap(String text, Font font, double size, double max) {
        List<String> out = new ArrayList<>();
        if (text.isEmpty()) {
            out.add("");
            return out;
        }
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ", -1)) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (width(candidate, font, size) <= max) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            if (!line.isEmpty()) {
                out.add(line.toString());
                line.setLength(0);
            }
            String w = word;
            while (width(w, font, size) > max && w.length() > 1) {
                int cut = w.length() - 1;
                while (cut > 1 && width(w.substring(0, cut), font, size) > max) {
                    cut--;
                }
                out.add(w.substring(0, cut));
                w = w.substring(cut);
            }
            line.append(w);
        }
        out.add(line.toString());
        return out;
    }

    /** Una riga di testo così com'è, senza a capo, alla posizione data (in basso a sinistra). */
    public void text(double x, double baseline, String text, Font font, double size) {
        page.append("BT /F").append(font.ordinal() + 1).append(' ').append(num(size)).append(" Tf ")
                .append(num(x)).append(' ').append(num(baseline)).append(" Td (").append(escape(text))
                .append(") Tj ET\n");
    }

    /** Una riga orizzontale grigia nella larghezza utile. */
    public void rule() {
        ensure(8);
        y -= 4;
        page.append("0.8 G 0.6 w ").append(num(MARGIN)).append(' ').append(num(y)).append(" m ")
                .append(num(WIDTH - MARGIN)).append(' ').append(num(y)).append(" l S\n");
        y -= 4;
    }

    /** Un rettangolo pieno, in grigio ({@code 0} nero, {@code 1} bianco). */
    public void box(double x, double bottom, double w, double h, double gray) {
        page.append(num(gray)).append(" g ").append(num(x)).append(' ').append(num(bottom)).append(' ')
                .append(num(w)).append(' ').append(num(h)).append(" re f 0 g\n");
    }

    /** L'altezza corrente, per chi disegna da sé (tabelle). */
    public double cursor() {
        return y;
    }

    /** Scende di {@code h}, con una pagina nuova se non c'è posto. Restituisce la base della riga. */
    public double line(double h) {
        ensure(h);
        y -= h;
        return y;
    }

    /**
     * Un'immagine ARGB, scalata per stare nella larghezza utile.
     *
     * @param argb i pixel riga per riga
     */
    public void image(int width, int height, int[] argb) {
        byte[] rgb = new byte[width * height * 3];
        for (int i = 0; i < width * height; i++) {
            int p = argb[i];
            int a = (p >>> 24) & 0xff;
            // Sul bianco: la trasparenza diventa sfondo bianco.
            rgb[i * 3] = (byte) blend((p >> 16) & 0xff, a);
            rgb[i * 3 + 1] = (byte) blend((p >> 8) & 0xff, a);
            rgb[i * 3 + 2] = (byte) blend(p & 0xff, a);
        }
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        d.setInput(rgb);
        d.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        while (!d.finished()) {
            z.write(buf, 0, d.deflate(buf));
        }
        d.end();
        images.add(new Image(width, height, z.toByteArray()));
        int index = images.size();
        double scale = Math.min(1.0, contentWidth() / width);
        double w = width * scale;
        double h = height * scale;
        if (h > HEIGHT - 2 * MARGIN) {
            double s = (HEIGHT - 2 * MARGIN) / h;
            w *= s;
            h *= s;
        }
        ensure(h);
        y -= h;
        pageImages.getLast().add(index);
        page.append("q ").append(num(w)).append(" 0 0 ").append(num(h)).append(' ').append(num(MARGIN)).append(' ')
                .append(num(y)).append(" cm /Im").append(index).append(" Do Q\n");
    }

    private static int blend(int c, int a) {
        return (c * a + 255 * (255 - a)) / 255;
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** Il testo in WinAnsi, con {@code ( ) \} protetti e i caratteri che non ci sono come {@code ?}. */
    static String escape(String s) {
        CharsetEncoder enc = WIN_ANSI.newEncoder().onUnmappableCharacter(CodingErrorAction.REPLACE)
                .onMalformedInput(CodingErrorAction.REPLACE).replaceWith(new byte[] {'?'});
        ByteBuffer bytes;
        try {
            bytes = enc.encode(CharBuffer.wrap(s.replace('\t', ' ')));
        } catch (java.nio.charset.CharacterCodingException e) {
            bytes = ByteBuffer.wrap(s.getBytes(StandardCharsets.US_ASCII));
        }
        StringBuilder sb = new StringBuilder();
        while (bytes.hasRemaining()) {
            int b = bytes.get() & 0xff;
            if (b == '(' || b == ')' || b == '\\') {
                sb.append('\\').append((char) b);
            } else if (b < 32) {
                sb.append(' ');
            } else if (b > 126) {
                sb.append('\\').append(String.format(Locale.ROOT, "%03o", b));
            } else {
                sb.append((char) b);
            }
        }
        return sb.toString();
    }

    /** I byte del documento. */
    public byte[] toBytes() {
        Out out = new Out();
        out.raw("%PDF-1.4\n%âãÏÓ\n");
        int fonts = Font.values().length;
        int firstImage = 3 + fonts;
        int firstPage = firstImage + images.size();
        int total = firstPage + pages.size() * 2 - 1;
        long[] offsets = new long[total + 1];
        offsets[1] = out.size();
        out.raw("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        offsets[2] = out.size();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            kids.append(firstPage + i * 2).append(" 0 R ");
        }
        out.raw("2 0 obj\n<< /Type /Pages /Count " + pages.size() + " /Kids [" + kids.toString().strip()
                + "] >>\nendobj\n");
        for (Font f : Font.values()) {
            int n = 3 + f.ordinal();
            offsets[n] = out.size();
            out.raw(n + " 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /" + f.base
                    + " /Encoding /WinAnsiEncoding >>\nendobj\n");
        }
        for (int i = 0; i < images.size(); i++) {
            Image im = images.get(i);
            int n = firstImage + i;
            offsets[n] = out.size();
            out.raw(n + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + im.width() + " /Height " + im.height()
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /Length "
                    + im.deflated().length + " >>\nstream\n");
            out.bytes(im.deflated());
            out.raw("\nendstream\nendobj\n");
        }
        StringBuilder fontRes = new StringBuilder();
        for (Font f : Font.values()) {
            fontRes.append("/F").append(f.ordinal() + 1).append(' ').append(3 + f.ordinal()).append(" 0 R ");
        }
        for (int i = 0; i < pages.size(); i++) {
            int pageObj = firstPage + i * 2;
            int contentObj = pageObj + 1;
            StringBuilder xobjects = new StringBuilder();
            for (int index : pageImages.get(i)) {
                xobjects.append("/Im").append(index).append(' ').append(firstImage + index - 1).append(" 0 R ");
            }
            offsets[pageObj] = out.size();
            out.raw(pageObj + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + (int) WIDTH + " "
                    + (int) HEIGHT + "] /Resources << /Font << " + fontRes.toString().strip() + " >>"
                    + (xobjects.isEmpty() ? "" : " /XObject << " + xobjects.toString().strip() + " >>")
                    + " >> /Contents " + contentObj + " 0 R >>\nendobj\n");
            byte[] content = pages.get(i).toString().getBytes(StandardCharsets.ISO_8859_1);
            offsets[contentObj] = out.size();
            out.raw(contentObj + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
            out.bytes(content);
            out.raw("\nendstream\nendobj\n");
        }
        long xref = out.size();
        StringBuilder table = new StringBuilder("xref\n0 " + (total + 1) + "\n0000000000 65535 f \n");
        for (int i = 1; i <= total; i++) {
            table.append(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[i]));
        }
        out.raw(table.toString());
        out.raw("trailer\n<< /Size " + (total + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    /** Il numero di pagine. */
    public int pageCount() {
        return pages.size();
    }

    private static final class Out extends ByteArrayOutputStream {
        void raw(String s) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            write(b, 0, b.length);
        }

        void bytes(byte[] b) {
            write(b, 0, b.length);
        }
    }
}
