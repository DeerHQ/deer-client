package deer.client.app.widgets.pdf;

import deer.client.app.widgets.pdf.PdfProblem.Kind;
import java.awt.Color;
import java.awt.Paint;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.io.RandomAccessRead;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;

/**
 * Un PDF letto da una cella, aperto per disegnarne le pagine (ADR 0033). È un
 * dato non fidato: PDFBox qui disegna e basta, senza eseguire script, seguire
 * collegamenti o aprire altri file, e ha limiti su memoria, pixel e tempo. Ogni
 * guaio esce come {@link PdfProblem}, mai come eccezione della libreria.
 *
 * <p>Non è per più thread insieme, e non si usa sul thread JavaFX.
 */
public final class PdfFile implements AutoCloseable {
    /** I pixel di una pagina disegnata, al massimo: 96 MB di memoria. */
    static final long MAX_PAGE_PIXELS = 24_000_000;
    /** Il lato più lungo di una pagina disegnata: di più, alcune schede grafiche non lo tengono. */
    static final int MAX_SIDE = 8192;
    /** La memoria che PDFBox può usare per i pezzi che scrive. */
    private static final long MAX_SCRATCH = 128L << 20;

    static {
        // Niente ricerca dei caratteri di tutto il sistema, e niente file temporanei con pezzi del PDF.
        FontMappers.set(new PdfFonts());
        ImageIO.setUseCache(false);
        PdfFilters.install();
    }

    private final PDDocument document;
    private final int pages;
    private final Renderer renderer;

    private PdfFile(PDDocument document) {
        this.document = document;
        this.pages = document.getNumberOfPages();
        this.renderer = new Renderer(document);
    }

    /**
     * Apre un PDF intero.
     *
     * @param cancelled vero quando il PDF non serve più
     */
    public static PdfFile open(byte[] bytes, BooleanSupplier cancelled) throws PdfProblem {
        PdfGuard guard = new PdfGuard(cancelled);
        return guarded(guard, () -> {
            guard.check();
            PDDocument document = Loader.loadPDF(new PdfSource(bytes), "", null, null,
                    MemoryUsageSetting.setupMainMemoryOnly(MAX_SCRATCH).streamCache);
            boolean opened = false;
            try {
                PdfFile file = new PdfFile(document);
                if (file.pages <= 0) {
                    throw new PdfProblem(Kind.BROKEN, null);
                }
                guard.check();
                opened = true;
                return file;
            } finally {
                if (!opened) {
                    document.close();
                }
            }
        });
    }

    /** Quante pagine ha. */
    public int pages() {
        return pages;
    }

    /**
     * Disegna una pagina larga {@code width} pixel, o meno se supererebbe i limiti.
     *
     * @param index la pagina, da zero
     * @param cancelled vero quando la pagina non serve più: il disegno si ferma
     */
    public PdfPage render(int index, double width, BooleanSupplier cancelled) throws PdfProblem {
        PdfGuard guard = new PdfGuard(cancelled);
        return guarded(guard, () -> {
            guard.check();
            PDPage page = document.getPage(index);
            PDRectangle box = page.getCropBox();
            boolean turned = page.getRotation() % 180 != 0;
            double w = turned ? box.getHeight() : box.getWidth();
            double h = turned ? box.getWidth() : box.getHeight();
            if (!(w > 0) || !(h > 0) || Double.isInfinite(w) || Double.isInfinite(h)) {
                throw new PdfProblem(Kind.BROKEN, null);
            }
            renderer.guard = guard;
            BufferedImage image = renderer.renderImage(index, (float) scale(w, h, width), ImageType.RGB);
            int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] |= 0xff000000;
            }
            guard.check();
            return new PdfPage(index, pages, w, image.getWidth(), image.getHeight(), pixels);
        });
    }

    /** Di quanto ingrandire una pagina di {@code w} per {@code h} punti perché sia larga {@code width} pixel. */
    static double scale(double w, double h, double width) {
        double scale = Math.max(1, width) / w;
        scale = Math.min(scale, MAX_SIDE / Math.max(w, h));
        return Math.min(scale, Math.sqrt(MAX_PAGE_PIXELS / (w * h)));
    }

    @Override
    public void close() {
        try {
            document.close();
        } catch (IOException | RuntimeException e) {
            // Era tutto in memoria: non resta niente da liberare.
        }
    }

    private interface Work<T> {
        T run() throws IOException;
    }

    /** Un PDF costruito male può far fallire la libreria in molti modi: qui diventano tutti un motivo. */
    private static <T> T guarded(PdfGuard guard, Work<T> work) throws PdfProblem {
        guard.enter();
        try {
            return work.run();
        } catch (PdfProblem e) {
            throw e;
        } catch (InvalidPasswordException e) {
            throw new PdfProblem(Kind.PROTECTED, e);
        } catch (IOException | RuntimeException | StackOverflowError e) {
            if (guard.failure() != null) {
                throw guard.failure();
            }
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof PdfProblem p) {
                    throw p;
                }
            }
            throw new PdfProblem(Kind.BROKEN, e);
        } catch (OutOfMemoryError e) {
            throw new PdfProblem(Kind.TOO_LARGE, e);
        } catch (LinkageError e) {
            // La cifratura con certificati vuole Bouncy Castle, che non c'è.
            throw new PdfProblem(Kind.PROTECTED, e);
        } finally {
            PdfGuard.leave();
        }
    }

    private static final class Renderer extends PDFRenderer {
        private PdfGuard guard;

        Renderer(PDDocument document) {
            super(document);
            // Un'immagine più grande della pagina disegnata si legge già ridotta.
            setSubsamplingAllowed(true);
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new Drawer(parameters, guard);
        }
    }

    /** Disegna guardando, prima di ogni istruzione della pagina, se deve fermarsi. */
    private static final class Drawer extends PageDrawer {
        private final PdfGuard guard;

        Drawer(PageDrawerParameters parameters, PdfGuard guard) throws IOException {
            super(parameters);
            this.guard = guard;
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            guard.check();
            super.processOperator(operator, operands);
        }

        @Override
        public void processPage(PDPage page) throws IOException {
            super.processPage(new Contents(page));
        }

        @Override
        public void drawImage(PDImage image) throws IOException {
            guard.check();
            long width = image.getWidth();
            long height = image.getHeight();
            if (image instanceof PDImageXObject x) {
                // PDFBox porta l'immagine e la sua maschera alla più grande delle due misure.
                for (PDImageXObject mask : new PDImageXObject[] {x.getSoftMask(), x.getMask()}) {
                    if (mask != null) {
                        width = Math.max(width, mask.getWidth());
                        height = Math.max(height, mask.getHeight());
                    }
                }
            }
            PDColorSpace colors = image.isStencil() ? null : image.getColorSpace();
            int components = colors == null ? 1 : colors.getNumberOfComponents();
            if (width * height > PdfFilters.MAX_PIXELS
                    || (long) image.getWidth() * image.getHeight() > 4 * PdfFilters.MAX_PIXELS / Math.max(4, components)) {
                throw guard.fail(Kind.TOO_LARGE);
            }
            super.drawImage(image);
        }

        @Override
        public void shadingFill(COSName name) throws IOException {
            guard.check();
            if (!isMesh(getResources().getShading(name))) {
                super.shadingFill(name);
            }
        }

        @Override
        protected Paint getPaint(PDColor color) throws IOException {
            if (color.getColorSpace() instanceof PDPattern patterns
                    && patterns.getPattern(color) instanceof PDShadingPattern p && isMesh(p.getShading())) {
                return new Color(0, 0, 0, 0);
            }
            return super.getPaint(color);
        }

        /**
         * Le sfumature a maglia (tipi 4-7) non si disegnano: PDFBox passa ogni pixel di ogni triangolo, e
         * tiene in memoria ogni punto dei lati, senza un posto dove fermarlo.
         */
        private static boolean isMesh(PDShading shading) {
            return shading != null && shading.getShadingType() >= 4;
        }
    }

    /**
     * La pagina con le istruzioni lette dai filtri: PDFBox, se sono compresse una
     * volta sola, le decomprime per conto suo e senza un limite.
     */
    private static final class Contents extends PDPage {
        private final PDPage page;

        Contents(PDPage page) {
            super(page.getCOSObject());
            this.page = page;
        }

        @Override
        public PDResources getResources() {
            return page.getResources();
        }

        @Override
        public RandomAccessRead getContentsForStreamParsing() throws IOException {
            return getContentsForRandomAccess();
        }
    }
}
