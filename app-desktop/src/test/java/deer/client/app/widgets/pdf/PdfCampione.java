package deer.client.app.widgets.pdf;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;

/** I PDF delle prove, fatti sul momento: un titolo e un rettangolo nero per pagina, senza caratteri incorporati. */
public final class PdfCampione {
    private PdfCampione() {}

    /** Un PDF di {@code pages} pagine A5, più lungo di {@code extra} byte che non si comprimono. */
    public static byte[] pages(int pages, int extra) throws IOException {
        return write(pages, extra, false);
    }

    /** Un PDF che si apre solo con una password, che nessuno conosce. */
    static byte[] locked() throws IOException {
        return write(1, 0, true);
    }

    /**
     * Un PDF scritto a mano, con una pagina di 200 per 200 punti: le risorse della pagina, le sue istruzioni
     * (l'oggetto 4, fatto con {@link #stream}) e gli altri oggetti, dal 5 in poi.
     */
    static byte[] raw(String resources, byte[] contents, byte[]... others) {
        List<byte[]> objects = new ArrayList<>(List.of(ascii("<</Type/Catalog/Pages 2 0 R>>"),
                ascii("<</Type/Pages/Kids[3 0 R]/Count 1>>"),
                ascii("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Contents 4 0 R/Resources<<" + resources
                        + ">>>>"), contents));
        objects.addAll(List.of(others));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ascii("%PDF-1.4\n"));
        StringBuilder table = new StringBuilder("0000000000 65535 f \n");
        for (int i = 0; i < objects.size(); i++) {
            table.append(String.format(Locale.ROOT, "%010d 00000 n \n", out.size()));
            out.writeBytes(ascii((i + 1) + " 0 obj\n"));
            out.writeBytes(objects.get(i));
            out.writeBytes(ascii("\nendobj\n"));
        }
        int start = out.size();
        out.writeBytes(ascii("xref\n0 " + (objects.size() + 1) + "\n" + table + "trailer\n<</Size "
                + (objects.size() + 1) + "/Root 1 0 R>>\nstartxref\n" + start + "\n%%EOF\n"));
        return out.toByteArray();
    }

    /** Un oggetto con dati: le voci del dizionario, ciò che sta fra {@code stream} e i dati, i dati. */
    static byte[] stream(String entries, String separator, byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ascii("<<" + entries + "/Length " + data.length + ">>\nstream" + separator));
        out.writeBytes(data);
        out.writeBytes(ascii("\nendstream"));
        return out.toByteArray();
    }

    static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] write(int pages, int extra, boolean locked) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            for (int i = 1; i <= pages; i++) {
                PDPage page = new PDPage(PDRectangle.A5);
                doc.addPage(page);
                try (PDPageContentStream out = new PDPageContentStream(doc, page)) {
                    out.beginText();
                    out.setFont(new PDType1Font(i % 2 == 0 ? FontName.TIMES_BOLD : FontName.HELVETICA), 24);
                    out.newLineAtOffset(40, 500);
                    out.showText("Pagina " + i);
                    out.endText();
                    out.addRect(40, 100, 100 * i, 50);
                    out.fill();
                }
            }
            if (extra > 0) {
                byte[] noise = new byte[extra];
                new Random(623).nextBytes(noise);
                doc.getDocumentCatalog().getCOSObject().setItem(COSName.getPDFName("Riempimento"),
                        new PDStream(doc, new ByteArrayInputStream(noise)));
            }
            if (locked) {
                doc.protect(new StandardProtectionPolicy(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                        new AccessPermission()));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }
}
