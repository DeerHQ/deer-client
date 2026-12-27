package deer.client.app.widgets.pdf;

import java.io.IOException;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.io.RandomAccessReadView;

/**
 * I byte di un PDF come li legge PDFBox, con i limiti di {@link PdfGuard}: un file
 * fatto per tenere occupato chi lo legge si può fermare. Ciò che si legge da una
 * vista finisce in memoria, e quindi si conta: lo stesso pezzo può essere citato
 * mille volte.
 */
final class PdfSource extends RandomAccessReadBuffer {
    /** Quanto pesa uno spostamento o un byte solo, rispetto a un byte copiato. */
    private static final int CALL = 16;

    private final byte[] bytes;
    private final boolean view;
    /** Quella da cui leggono le viste, con una posizione sua. */
    private PdfSource views;

    PdfSource(byte[] bytes) {
        this(bytes, false);
    }

    private PdfSource(byte[] bytes, boolean view) {
        super(bytes);
        this.bytes = bytes;
        this.view = view;
    }

    @Override
    public int read() throws IOException {
        step(1);
        return super.read();
    }

    @Override
    public int read(byte[] b, int offset, int length) throws IOException {
        step(0);
        int read = super.read(b, offset, length);
        step(Math.max(0, read));
        return read;
    }

    @Override
    public void seek(long position) throws IOException {
        step(0);
        super.seek(position);
    }

    private void step(int read) throws IOException {
        PdfGuard guard = PdfGuard.current();
        if (guard != null) {
            guard.step(CALL);
            if (view) {
                guard.count(read);
            }
        }
    }

    @Override
    public RandomAccessReadView createView(long start, long length) throws IOException {
        checkClosed();
        if (views == null) {
            views = new PdfSource(bytes, true);
        }
        return new RandomAccessReadView(views, start, length);
    }

    @Override
    public void close() throws IOException {
        if (views != null) {
            views.close();
        }
        super.close();
    }
}
