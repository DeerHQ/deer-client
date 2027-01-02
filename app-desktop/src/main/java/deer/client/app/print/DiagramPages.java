package deer.client.app.print;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;

/**
 * Diagrammi sul foglio: ridotti a una pagina, o su più pagine con i tagli
 * messi negli spazi vuoti, così i riquadri restano interi dove si può.
 */
public final class DiagramPages {
    private DiagramPages() {}

    /** Un riquadro del piano: posizione dall'alto a sinistra, righe di testo, punto del padre. */
    public record Box(double x, double y, double width, double height, List<String> lines, Box parent) {}

    /** Il piano come disegno di una sola pagina grande. */
    public static byte[] plan(List<Box> boxes, List<String> titles, List<Double> titleTops) {
        double width = boxes.stream().mapToDouble(b -> b.x() + b.width()).max().orElse(100) + 10;
        double height = boxes.stream().mapToDouble(b -> b.y() + b.height()).max().orElse(100) + 10;
        try (Paper paper = new Paper()) {
            paper.newPage((float) width, (float) height);
            var out = paper.content();
            for (Box b : boxes) {
                if (b.parent() != null) {
                    float from = (float) (b.parent().x() + b.parent().width());
                    float to = (float) b.x();
                    float y1 = (float) (height - b.parent().y() - b.parent().height() / 2);
                    float y2 = (float) (height - b.y() - b.height() / 2);
                    out.setStrokingColor(Color.GRAY);
                    out.moveTo(from, y1);
                    out.lineTo((from + to) / 2, y1);
                    out.lineTo((from + to) / 2, y2);
                    out.lineTo(to, y2);
                    out.stroke();
                }
                out.setStrokingColor(Color.BLACK);
                out.addRect((float) b.x(), (float) (height - b.y() - b.height()), (float) b.width(),
                        (float) b.height());
                out.stroke();
                float y = (float) (height - b.y() - 14);
                for (int i = 0; i < b.lines().size() && i < 6; i++) {
                    String line = b.lines().get(i);
                    int n = Paper.fitting(line, (float) b.width() - 12, 10);
                    paper.text((float) b.x() + 6, y, line.substring(0, n), 10, i == 0, Color.BLACK);
                    y -= 13;
                }
            }
            for (int i = 0; i < titles.size(); i++) {
                paper.text(0, (float) (height - titleTops.get(i) - 11), titles.get(i), 10, true, Color.BLACK);
            }
            return paper.toBytes("");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Dove tagliare: a ogni passo l'ultimo punto vuoto nell'ultimo 40% della
     * pagina, altrimenti dove la pagina finisce.
     *
     * @return gli estremi delle fette, da 0 alla lunghezza
     */
    static List<Integer> cuts(boolean[] occupied, int page) {
        List<Integer> out = new ArrayList<>(List.of(0));
        int from = 0;
        while (occupied.length - from > page) {
            int cut = from + page;
            for (int i = from + page; i > from + page * 6 / 10; i--) {
                if (!occupied[i]) {
                    cut = i;
                    break;
                }
            }
            out.add(cut);
            from = cut;
        }
        out.add(occupied.length);
        return out;
    }

    /** Impagina un disegno di una pagina sola, con intestazione e numero su ogni foglio. */
    public static byte[] pages(byte[] source, String header, String pageWord, PrintOptions options) {
        try (PDDocument drawing = Loader.loadPDF(source); Paper paper = new Paper()) {
            PDRectangle box = drawing.getPage(0).getMediaBox();
            float margin = options.margin();
            float wide = options.width() - 2 * margin;
            float high = options.height() - 2 * margin - 16;
            float scale = options.fit() ? Math.min(1, Math.min(wide / box.getWidth(), high / box.getHeight()))
                    : options.scale() / 100f;
            // L'immagine serve solo a trovare gli spazi vuoti: un pixel ogni due punti, al più 16 milioni.
            float probe = (float) Math.min(0.5, Math.sqrt(16_000_000.0 / (box.getWidth() * box.getHeight())));
            BufferedImage image = new PDFRenderer(drawing).renderImage(0, probe, ImageType.GRAY);
            boolean[] columns = new boolean[image.getWidth()];
            boolean[] rows = new boolean[image.getHeight()];
            for (int y = 0; y < rows.length; y++) {
                for (int x = 0; x < columns.length; x++) {
                    // I collegamenti sono chiari: solo i tratti scuri contano come occupato.
                    if ((image.getRGB(x, y) & 0xff) < 100) {
                        columns[x] = true;
                        rows[y] = true;
                    }
                }
            }
            List<Integer> across = cuts(columns, Math.max(1, (int) (wide / scale * probe)));
            List<Integer> down = cuts(rows, Math.max(1, (int) (high / scale * probe)));
            PDFormXObject form = new LayerUtility(paper.document).importPageAsForm(drawing, 0);
            int page = 0;
            for (int j = 0; j + 1 < down.size(); j++) {
                for (int i = 0; i + 1 < across.size(); i++) {
                    paper.newPage(options.width(), options.height());
                    page++;
                    paper.text(margin, options.height() - margin - 8, header + " · " + pageWord + " " + page, 8,
                            true, Color.BLACK);
                    float left = across.get(i) / probe;
                    float top = down.get(j) / probe;
                    float width = Math.min(box.getWidth() - left, (across.get(i + 1) - across.get(i)) / probe);
                    float height = Math.min(box.getHeight() - top, (down.get(j + 1) - down.get(j)) / probe);
                    var out = paper.content();
                    out.saveGraphicsState();
                    out.addRect(margin, margin + high - height * scale, width * scale, height * scale);
                    out.clip();
                    out.transform(new Matrix(scale, 0, 0, scale, margin - left * scale,
                            margin + high - (box.getHeight() - top) * scale));
                    out.drawForm(form);
                    out.restoreGraphicsState();
                }
            }
            // Il disegno di origine resta aperto finché si salva.
            return paper.toBytes(options.pages());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
