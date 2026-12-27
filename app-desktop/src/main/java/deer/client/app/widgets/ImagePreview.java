package deer.client.app.widgets;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.function.BooleanSupplier;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Legge un'immagine fuori dal thread JavaFX. Le misure si guardano prima di
 * decomprimerla: un file piccolo può dichiarare un'immagine che non starebbe in
 * memoria. Di una GIF animata JavaFX tiene tutti i fotogrammi: se insieme sono
 * troppi si mostra solo il primo.
 */
final class ImagePreview {
    /** I pixel di un'immagine, con tutti i fotogrammi, al massimo: di solito 200 MB di memoria. */
    static final long MAX_PIXELS = 50_000_000;

    /**
     * Le misure dichiarate.
     *
     * @param pixels i pixel di un fotogramma; -1 se non si sa
     * @param frames quanti fotogrammi; {@link Integer#MAX_VALUE} se non si riescono a contare
     */
    record Size(long pixels, int frames) {
        /** Vero se tutti i fotogrammi insieme stanno nel limite. */
        boolean wholeFits() {
            return pixels > 0 && pixels <= MAX_PIXELS / frames;
        }
    }

    private interface Reading<T> {
        T from(ImageReader reader) throws IOException;
    }

    private ImagePreview() {}

    /** L'immagine, o {@code null} se è troppo grande, se non si legge o se non serve più. */
    static Image read(byte[] bytes, BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) {
            return null;
        }
        Size size = size(bytes);
        if (size.pixels() <= 0 || size.pixels() > MAX_PIXELS || cancelled.getAsBoolean()) {
            return null;
        }
        return size.wholeFits() ? new Image(new ByteArrayInputStream(bytes)) : firstFrame(bytes);
    }

    /** Quanto dichiara di essere grande l'immagine. */
    static Size size(byte[] bytes) throws IOException {
        boolean gif = "GIF".equals(ValueFormats.imageFormat(bytes));
        Size size = with(bytes, reader -> {
            long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
            return new Size(pixels, gif ? frames(reader) : 1);
        });
        if (size == null) {
            return new Size(-1, 1);
        }
        if (!gif || bytes.length < 10) {
            return size;
        }
        // JavaFX dà a ogni fotogramma le misure dello schermo della GIF, anche se il fotogramma è più piccolo.
        long screen = (long) (bytes[6] & 0xff | (bytes[7] & 0xff) << 8) * (bytes[8] & 0xff | (bytes[9] & 0xff) << 8);
        return new Size(Math.max(size.pixels(), screen), size.frames());
    }

    private static int frames(ImageReader reader) {
        try {
            return Math.max(1, reader.getNumImages(true));
        } catch (IOException | RuntimeException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static Image firstFrame(byte[] bytes) throws IOException {
        BufferedImage frame = with(bytes, reader -> reader.read(0));
        if (frame == null) {
            return null;
        }
        int width = frame.getWidth();
        WritableImage image = new WritableImage(width, frame.getHeight());
        int[] row = new int[width];
        for (int y = 0; y < frame.getHeight(); y++) {
            frame.getRGB(0, y, width, 1, row, 0, width);
            image.getPixelWriter().setPixels(0, y, width, 1, PixelFormat.getIntArgbInstance(), row, 0, width);
        }
        return image;
    }

    /** Ciò che il lettore di ImageIO dice dell'immagine, o {@code null} se nessuno la riconosce o se è rovinata. */
    private static <T> T with(byte[] bytes, Reading<T> reading) throws IOException {
        ImageIO.setUseCache(false);
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, false, true);
                return reading.from(reader);
            } catch (RuntimeException e) {
                return null;
            } finally {
                reader.dispose();
            }
        }
    }
}
