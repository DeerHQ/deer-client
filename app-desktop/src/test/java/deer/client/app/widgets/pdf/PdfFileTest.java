package deer.client.app.widgets.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.zip.Deflater;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.jupiter.api.Test;

/** I PDF del pannello «Valore»: si disegnano, e uno fatto male dà un motivo e mai altro. */
class PdfFileTest {
    private static final BooleanSupplier GO = () -> false;

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static PdfProblem.Kind problem(byte[] bytes) {
        return assertThrows(PdfProblem.class, () -> {
            try (PdfFile file = PdfFile.open(bytes, GO)) {
                file.render(0, 200, GO);
            }
        }).kind();
    }

    private static long dark(PdfPage page) {
        return Arrays.stream(page.argb()).filter(p -> (p & 0xff) < 64).count();
    }

    @Test
    void leTrePagineSiDisegnanoAllaLarghezzaChiesta() throws Exception {
        try (PdfFile file = PdfFile.open(PdfCampione.pages(3, 0), GO)) {
            assertEquals(3, file.pages());
            long before = 0;
            for (int i = 0; i < 3; i++) {
                PdfPage page = file.render(i, 420, GO);
                assertEquals(i, page.index());
                assertEquals(3, page.pages());
                assertEquals(420, page.width(), 1);
                assertEquals(page.width() * page.height(), page.argb().length);
                assertTrue(Arrays.stream(page.argb()).allMatch(p -> p >>> 24 == 0xff), "pixel opachi");
                // Il rettangolo nero è più largo a ogni pagina.
                assertTrue(dark(page) > before, "pagina " + (i + 1) + ": " + dark(page));
                before = dark(page);
            }
        }
    }

    @Test
    void unaPaginaIngranditaMoltoRestaNeiLimiti() {
        double scale = PdfFile.scale(420, 595, 1_000_000);
        assertTrue(595 * scale <= PdfFile.MAX_SIDE + 1);
        assertTrue(420 * scale * 595 * scale <= PdfFile.MAX_PAGE_PIXELS + 1);
        assertEquals(2, PdfFile.scale(420, 595, 840), 1e-9);
    }

    @Test
    void unPdfRovinatoLoDice() {
        assertEquals(PdfProblem.Kind.BROKEN, problem(ascii("%PDF-1.7\nnon è un PDF")));
        assertEquals(PdfProblem.Kind.BROKEN, problem(ascii("%PDF-")));
    }

    @Test
    void unPdfProtettoDiceCheServeLaPassword() throws Exception {
        assertEquals(PdfProblem.Kind.PROTECTED, problem(PdfCampione.locked()));
    }

    @Test
    void unPdfTroncatoNonDaMaiUnAltraEccezione() throws Exception {
        byte[] whole = PdfCampione.pages(3, 0);
        for (int length = 5; length < whole.length; length += 97) {
            try (PdfFile file = PdfFile.open(Arrays.copyOf(whole, length), GO)) {
                file.render(0, 100, GO);
            } catch (PdfProblem e) {
                assertEquals(PdfProblem.Kind.BROKEN, e.kind(), "a " + length + " byte");
            }
        }
    }

    /** Più di quanto un pezzo può diventare. */
    private static final int BOMB = (int) PdfFilters.MAX_OTHER + (1 << 20);

    private static byte[] deflated(byte[] data, boolean headless) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, headless);
        try {
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!deflater.finished()) {
                out.write(buffer, 0, deflater.deflate(buffer));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    /** Zeri in RunLength: due byte ne danno 128. */
    private static byte[] runs(int length) {
        byte[] out = new byte[length / 128 * 2 + 1];
        for (int i = 0; i + 1 < out.length; i += 2) {
            out[i] = (byte) 129;
        }
        out[out.length - 1] = (byte) 128;
        return out;
    }

    /** Zeri in LZW: ogni codice ne dà uno più del precedente, circa 7 MB per giro della tabella. */
    private static byte[] lzw(int rounds) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            out.writeBits(256, 9);
            for (int round = 0; round < rounds; round++) {
                out.writeBits(0, 9);
                for (int code = 258; code < 4096; code++) {
                    out.writeBits(code, code + 1 >= 2048 ? 12 : code + 1 >= 1024 ? 11 : code + 1 >= 512 ? 10 : 9);
                }
                out.writeBits(256, 12);
            }
            out.writeBits(257, 9);
            out.writeBits(0, 7);
        }
        return bytes.toByteArray();
    }

    private static byte[] page(String filter, String separator, byte[] data) {
        return PdfCampione.raw("", PdfCampione.stream("/Filter" + filter, separator, data));
    }

    @Test
    void unPezzoCheDecompressoNonStarebbeInMemoriaSiRifiuta() throws Exception {
        byte[] zeros = new byte[BOMB];
        byte[] zlib = deflated(zeros, false);
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(page("/FlateDecode", "\n", zlib)));
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(page("/FlateDecode", " \n", zlib)), "spazio dopo stream");
        byte[] raw = deflated(zeros, true);
        byte[] fake = new byte[raw.length + 2];
        fake[0] = 'x';
        fake[1] = 'x';
        System.arraycopy(raw, 0, fake, 2, raw.length);
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(page("/FlateDecode", "\n", fake)), "intestazione falsa");
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(page("/RunLengthDecode", "\n", runs(BOMB))), "RunLength");
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(page("/LZWDecode", "\n", lzw(6))), "LZW");
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(page("[/FlateDecode/RunLengthDecode]", "\n",
                deflated(runs(BOMB), false))), "due filtri in fila");
    }

    @Test
    void iFiltriConIlLimiteLeggonoUnaPaginaNormale() throws Exception {
        byte[] black = PdfCampione.ascii("0 g 20 20 100 100 re f");
        for (byte[] pdf : List.of(page("/FlateDecode", "\n", deflated(black, false)),
                page("[/FlateDecode]", " \n", deflated(black, false)),
                PdfCampione.raw("", PdfCampione.stream("", "\n", black)))) {
            try (PdfFile file = PdfFile.open(pdf, GO)) {
                assertTrue(dark(file.render(0, 200, GO)) > 5000);
            }
        }
    }

    @Test
    void unImmagineSiMisuraDaiSuoiDatiEConLaMaschera() throws Exception {
        byte[] draw = PdfCampione.stream("", "\n", PdfCampione.ascii("q 100 0 0 100 0 0 cm /I Do Q"));
        String image = "/Type/XObject/Subtype/Image/ColorSpace/DeviceGray/BitsPerComponent 8";
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_BYTE_GRAY), "jpeg", jpeg));
        String small = image + "/Width 8/Height 8";
        byte[] honest = jpeg.toByteArray();
        try (PdfFile file = PdfFile.open(PdfCampione.raw("/XObject<</I 5 0 R>>", draw,
                PdfCampione.stream(small + "/Filter/DCTDecode", "\n", honest)), GO)) {
            assertTrue(dark(file.render(0, 200, GO)) > 5000);
        }
        byte[] liar = honest.clone();
        int frame = 0;
        while ((liar[frame] & 0xff) != 0xff || (liar[frame + 1] & 0xff) != 0xc0) {
            frame++;
        }
        // Altezza e larghezza, dopo la lunghezza del segmento e i bit per campione: 30000 per 30000.
        liar[frame + 5] = liar[frame + 7] = 30000 >> 8;
        liar[frame + 6] = liar[frame + 8] = 30000 & 0xff;
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(PdfCampione.raw("/XObject<</I 5 0 R>>", draw,
                PdfCampione.stream(small + "/Filter/DCTDecode", "\n", liar))), "JPEG più grande del dichiarato");
        assertEquals(PdfProblem.Kind.TOO_LARGE, problem(PdfCampione.raw("/XObject<</I 5 0 R>>", draw,
                PdfCampione.stream(small + "/SMask 6 0 R", "\n", new byte[64]),
                PdfCampione.stream(image + "/Width 20000/Height 20000", "\n", new byte[64]))), "maschera");
    }

    /** Ventimila triangoli grandi come la pagina: disegnati, terrebbero occupato PDFBox a lungo. */
    @Test
    void leSfumatureAMagliaNonSiDisegnano() throws Exception {
        ByteArrayOutputStream mesh = new ByteArrayOutputStream();
        for (int i = 0; i < 20_000; i++) {
            mesh.writeBytes(new byte[] {0, 0, 0, -1, 0, 0, 0, -1, 0, -1, 0, 0, 0, 0, -1, -1, 0, 0});
        }
        String resources = "/Shading<</S 5 0 R>>/Pattern<</P<</PatternType 2/Shading 5 0 R>>>>";
        byte[] pdf = PdfCampione.raw(resources, PdfCampione.stream("", "\n",
                        PdfCampione.ascii("/S sh /Pattern cs /P scn 0 0 200 200 re f 0 g 20 20 100 100 re f")),
                PdfCampione.stream("/ShadingType 4/ColorSpace/DeviceRGB/BitsPerCoordinate 8/BitsPerComponent 8"
                        + "/BitsPerFlag 8/Decode[0 200 0 200 0 1 0 1 0 1]", "\n", mesh.toByteArray()));
        try (PdfFile file = PdfFile.open(pdf, GO)) {
            PdfPage page = file.render(0, 200, GO);
            assertTrue(dark(page) > 5000);
            assertEquals(0, Arrays.stream(page.argb()).filter(p -> (p >> 16 & 0xff) > 200 && (p & 0xff) < 64).count(),
                    "pixel rossi");
        }
    }

    @Test
    void ilDisegnoSiFermaQuandoNonServePiu() throws Exception {
        byte[] bytes = PdfCampione.pages(1, 0);
        assertEquals(PdfProblem.Kind.CANCELLED,
                assertThrows(PdfProblem.class, () -> PdfFile.open(bytes, () -> true)).kind());
        try (PdfFile file = PdfFile.open(bytes, GO)) {
            // Al terzo controllo, dentro la pagina: il primo è prima di cominciare.
            int[] asked = {0};
            assertEquals(PdfProblem.Kind.CANCELLED,
                    assertThrows(PdfProblem.class, () -> file.render(0, 200, () -> ++asked[0] >= 3)).kind());
            assertEquals(3, asked[0]);
            // Il file resta aperto: la pagina si può chiedere di nuovo.
            assertTrue(dark(file.render(0, 200, GO)) > 0);
        }
    }

    @Test
    void ilCarattereMancanteSiSceglieSimile() {
        assertEquals(List.of(), PdfFonts.candidates("Helvetica", false, false));
        assertTrue(PdfFonts.candidates("ABCDEF+TimesNewRomanPS-BoldMT", false, false).contains("timesbd.ttf"));
        assertTrue(PdfFonts.candidates("Sconosciuto", true, false).contains("times.ttf"));
        assertTrue(PdfFonts.candidates("Courier-Oblique", false, false).contains("LiberationMono-Italic.ttf"));
        assertTrue(PdfFonts.candidates(null, false, true).contains("cour.ttf"));
    }
}
