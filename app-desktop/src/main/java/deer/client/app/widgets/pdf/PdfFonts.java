package deer.client.app.widgets.pdf;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.fontbox.FontBoxFont;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.font.CIDFontMapping;
import org.apache.pdfbox.pdmodel.font.FontMapper;
import org.apache.pdfbox.pdmodel.font.FontMapping;
import org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;

/**
 * Il carattere da usare quando un PDF non porta il suo. PDFBox da solo legge
 * tutti i caratteri del sistema e ne scrive l'elenco nella cartella
 * dell'utente: la prima pagina aspetterebbe a lungo. Qui si cercano solo pochi
 * file noti, per somiglianza (con grazie, senza, a larghezza fissa); se non ci
 * sono vale Liberation Sans, che è dentro PDFBox.
 */
final class PdfFonts implements FontMapper {
    private static final String BUNDLED = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";
    private static final List<Path> FOLDERS = folders();

    private final Map<String, TrueTypeFont> loaded = new HashMap<>();

    @Override
    public FontMapping<TrueTypeFont> getTrueTypeFont(String baseFont, PDFontDescriptor descriptor) {
        return new FontMapping<>(font(baseFont, descriptor), true);
    }

    @Override
    public FontMapping<FontBoxFont> getFontBoxFont(String baseFont, PDFontDescriptor descriptor) {
        return new FontMapping<>(font(baseFont, descriptor), true);
    }

    @Override
    public CIDFontMapping getCIDFont(String baseFont, PDFontDescriptor descriptor, PDCIDSystemInfo info) {
        return new CIDFontMapping(null, font(baseFont, descriptor), true);
    }

    private synchronized TrueTypeFont font(String baseFont, PDFontDescriptor descriptor) {
        for (String name : candidates(baseFont, descriptor != null && descriptor.isSerif(),
                descriptor != null && descriptor.isFixedPitch())) {
            TrueTypeFont known = loaded.get(name);
            if (known != null) {
                return known;
            }
            for (Path folder : FOLDERS) {
                Path file = folder.resolve(name);
                if (Files.isRegularFile(file)) {
                    try {
                        TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(Files.readAllBytes(file)));
                        loaded.put(name, font);
                        return font;
                    } catch (IOException | RuntimeException e) {
                        // Un file rovinato: si prova il prossimo.
                    }
                }
            }
        }
        return loaded.computeIfAbsent(BUNDLED, PdfFonts::bundled);
    }

    private static TrueTypeFont bundled(String resource) {
        try (InputStream in = PDFont.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(resource);
            }
            return new TTFParser().parse(new RandomAccessReadBuffer(in.readAllBytes()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** I file da provare, dal più adatto; vuoto se basta il carattere incluso. */
    static List<String> candidates(String baseFont, boolean serif, boolean fixed) {
        String name = baseFont == null ? "" : baseFont.toLowerCase(Locale.ROOT);
        boolean bold = name.contains("bold") || name.contains("black");
        boolean italic = name.contains("italic") || name.contains("oblique");
        int style = (bold ? 1 : 0) + (italic ? 2 : 0);
        String liberation = List.of("Regular", "Bold", "Italic", "BoldItalic").get(style) + ".ttf";
        String mac = List.of("", " Bold", " Italic", " Bold Italic").get(style) + ".ttf";
        if (fixed || name.contains("courier") || name.contains("mono") || name.contains("consol")) {
            return List.of("Courier New" + mac, List.of("cour", "courbd", "couri", "courbi").get(style) + ".ttf",
                    "LiberationMono-" + liberation, bold ? "DejaVuSansMono-Bold.ttf" : "DejaVuSansMono.ttf");
        }
        if (name.contains("times") || name.contains("roman") || name.contains("georgia") || name.contains("garamond")
                || serif && !name.contains("sans")) {
            return List.of("Times New Roman" + mac, List.of("times", "timesbd", "timesi", "timesbi").get(style) + ".ttf",
                    "LiberationSerif-" + liberation, bold ? "DejaVuSerif-Bold.ttf" : "DejaVuSerif.ttf");
        }
        if (style == 0) {
            return List.of();
        }
        return List.of("Arial" + mac, List.of("", "arialbd", "ariali", "arialbi").get(style) + ".ttf",
                "LiberationSans-" + liberation, bold ? "DejaVuSans-Bold.ttf" : "DejaVuSans-Oblique.ttf");
    }

    private static List<Path> folders() {
        String windows = System.getenv("WINDIR");
        return List.of(Path.of("/System/Library/Fonts/Supplemental"),
                Path.of(windows == null || windows.isBlank() ? "C:/Windows" : windows, "Fonts"),
                Path.of("/usr/share/fonts/truetype/liberation"), Path.of("/usr/share/fonts/truetype/liberation2"),
                Path.of("/usr/share/fonts/liberation-serif-fonts"), Path.of("/usr/share/fonts/liberation-mono-fonts"),
                Path.of("/usr/share/fonts/liberation-sans-fonts"), Path.of("/usr/share/fonts/truetype"),
                Path.of("/usr/share/fonts/truetype/dejavu"));
    }
}
