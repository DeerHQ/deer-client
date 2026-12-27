package deer.client.app.widgets.pdf;

import deer.client.app.widgets.pdf.PdfProblem.Kind;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Map;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.filter.DecodeResult;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;

/**
 * Mette un limite a ciò che i filtri di PDFBox decomprimono in memoria: pochi KB
 * possono diventare gigabyte. Il limite sta dove si decomprime, quindi vale per
 * ogni filtro, anche in fila, e per i pezzi cifrati (ADR 0033).
 */
final class PdfFilters {
    /** Quanto può diventare grande un'immagine dentro il PDF. */
    static final long MAX_IMAGE = 128L << 20;
    /** Quanto può diventare grande ogni altro pezzo: una pagina, un carattere, un elenco di oggetti. */
    static final long MAX_OTHER = 32L << 20;
    /** I pixel di un'immagine dentro il PDF, al massimo. */
    static final long MAX_PIXELS = 64_000_000;
    /** La riga più lunga di un'immagine: PDFBox ne tiene due in memoria prima di leggere. */
    private static final long MAX_ROW = 16L << 20;

    private PdfFilters() {}

    /**
     * Sostituisce i filtri di PDFBox, che non ha un modo per farlo.
     *
     * @throws IllegalStateException se PDFBox è cambiato: senza limiti nessun PDF si apre
     */
    static void install() {
        if (System.getProperty(Filter.SYSPROP_CCITTFAX_MAXBYTES) == null) {
            System.setProperty(Filter.SYSPROP_CCITTFAX_MAXBYTES, String.valueOf(MAX_OTHER));
        }
        try {
            Field field = FilterFactory.class.getDeclaredField("filters");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<COSName, Filter> filters = (Map<COSName, Filter>) field.get(FilterFactory.INSTANCE);
            // Il nome lungo e quello breve restano lo stesso filtro: PDFBox li confronta.
            Map<Filter, Filter> limited = new IdentityHashMap<>();
            Filter jpeg = filters.get(COSName.DCT_DECODE);
            filters.replaceAll((name, filter) -> limited.computeIfAbsent(filter, f -> new Limited(f, f == jpeg)));
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("PDFBox: filtri senza limite", e);
        }
    }

    /** Un filtro di PDFBox con i limiti del lavoro in corso; fuori da un lavoro non cambia niente. */
    private static final class Limited extends Filter {
        private final Filter filter;
        private final boolean jpeg;

        Limited(Filter filter, boolean jpeg) {
            this.filter = filter;
            this.jpeg = jpeg;
        }

        @Override
        public DecodeResult decode(InputStream encoded, OutputStream decoded, COSDictionary parameters, int index)
                throws IOException {
            return decode(encoded, decoded, parameters, index, DecodeOptions.DEFAULT);
        }

        @Override
        public DecodeResult decode(InputStream encoded, OutputStream decoded, COSDictionary parameters, int index,
                DecodeOptions options) throws IOException {
            PdfGuard guard = PdfGuard.current();
            if (guard == null) {
                return filter.decode(encoded, decoded, parameters, index, options);
            }
            guard.check();
            if (rowLength(getDecodeParams(parameters, index)) > MAX_ROW) {
                throw guard.fail(Kind.TOO_LARGE);
            }
            InputStream in = encoded;
            if (jpeg) {
                // Il JPEG si decomprime alle sue misure, qualunque cosa dica il dizionario del PDF.
                byte[] bytes = encoded.readAllBytes();
                if (jpegPixels(bytes) > MAX_PIXELS) {
                    throw guard.fail(Kind.TOO_LARGE);
                }
                in = new ByteArrayInputStream(bytes);
            }
            boolean image = COSName.IMAGE.equals(parameters.getDictionaryObject(COSName.SUBTYPE));
            return filter.decode(in, new Counted(decoded, guard, image ? MAX_IMAGE : MAX_OTHER), parameters, index,
                    options);
        }

        @Override
        protected void encode(InputStream input, OutputStream encoded, COSDictionary parameters) throws IOException {
            filter.encode(input, encoded, parameters, 0);
        }
    }

    /** I byte di una riga, come li calcola PDFBox prima di leggerla; 0 se non ne tiene. */
    private static long rowLength(COSDictionary params) {
        if (params == null || params.getInt(COSName.PREDICTOR) <= 1) {
            return 0;
        }
        double colors = Math.min(params.getInt(COSName.COLORS, 1), 32);
        double bits = params.getInt(COSName.BITS_PER_COMPONENT, 8);
        double columns = params.getInt(COSName.COLUMNS, 1);
        return (long) (Math.abs(colors * bits * columns) / 8);
    }

    private static long jpegPixels(byte[] bytes) throws IOException {
        ImageReader reader = Filter.findRasterReader("JPEG", "");
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            // Un a capo prima del JPEG si salta, come fa il filtro.
            if (in.read() != '\n') {
                in.seek(0);
            }
            reader.setInput(in, true, true);
            return (long) reader.getWidth(0) * reader.getHeight(0);
        } finally {
            reader.dispose();
        }
    }

    /** Conta ciò che un filtro scrive. */
    private static final class Counted extends OutputStream {
        private final OutputStream out;
        private final PdfGuard guard;
        private long left;

        Counted(OutputStream out, PdfGuard guard, long limit) {
            this.out = out;
            this.guard = guard;
            this.left = limit;
        }

        @Override
        public void write(int b) throws IOException {
            count(1);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int offset, int length) throws IOException {
            count(length);
            out.write(b, offset, length);
        }

        private void count(int bytes) throws PdfProblem {
            left -= bytes;
            if (left < 0) {
                throw guard.fail(Kind.TOO_LARGE);
            }
            guard.count(bytes);
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }
}
