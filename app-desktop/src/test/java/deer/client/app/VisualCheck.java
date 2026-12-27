package deer.client.app;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * Il confronto delle schermate con quelle di riferimento: pixel per pixel,
 * con una tolleranza sul colore (l'antialiasing cambia di poco) e una sulla
 * quota di pixel diversi (il cursore che lampeggia). Se non passa, scrive
 * un'immagine con i pixel diversi in rosso sopra la schermata sbiadita.
 */
final class VisualCheck {
    /** Di quanto può cambiare un canale (0–255) perché il pixel resti uguale. */
    static final int CHANNEL_TOLERANCE = 40;
    /** La quota massima di pixel diversi. */
    static final double MAX_DIFFERENT = 0.005;

    private VisualCheck() {
    }

    /** L'esito: pixel diversi su quelli totali; {@code sizeMismatch} se le dimensioni non tornano. */
    record Result(long different, long total, boolean sizeMismatch) {
        boolean passed() {
            return !sizeMismatch && different <= Math.floor(total * MAX_DIFFERENT);
        }

        double ratio() {
            return total == 0 ? 0 : (double) different / total;
        }
    }

    /** Confronta due immagini; se {@code diff} non è nullo e non passa, ci scrive l'immagine delle differenze. */
    static Result compare(BufferedImage expected, BufferedImage actual, Path diff) throws IOException {
        if (expected.getWidth() != actual.getWidth() || expected.getHeight() != actual.getHeight()) {
            return new Result(0, (long) actual.getWidth() * actual.getHeight(), true);
        }
        int w = actual.getWidth();
        int h = actual.getHeight();
        BufferedImage out = diff == null ? null : new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        long different = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = expected.getRGB(x, y);
                int b = actual.getRGB(x, y);
                boolean same = Math.abs(((a >> 16) & 0xff) - ((b >> 16) & 0xff)) <= CHANNEL_TOLERANCE
                        && Math.abs(((a >> 8) & 0xff) - ((b >> 8) & 0xff)) <= CHANNEL_TOLERANCE
                        && Math.abs((a & 0xff) - (b & 0xff)) <= CHANNEL_TOLERANCE;
                if (!same) {
                    different++;
                }
                if (out != null) {
                    int gray = (((b >> 16) & 0xff) + ((b >> 8) & 0xff) + (b & 0xff)) / 3;
                    int faded = 160 + gray * 95 / 255;
                    out.setRGB(x, y, same ? (faded << 16) | (faded << 8) | faded : 0xff0000);
                }
            }
        }
        Result r = new Result(different, (long) w * h, false);
        if (out != null && !r.passed()) {
            Files.createDirectories(diff.toAbsolutePath().getParent());
            ImageIO.write(out, "png", diff.toFile());
        }
        return r;
    }

    /** Legge un PNG. */
    static BufferedImage read(Path file) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        if (image == null) {
            throw new IOException("non è un'immagine: " + file.getFileName());
        }
        return image;
    }
}
