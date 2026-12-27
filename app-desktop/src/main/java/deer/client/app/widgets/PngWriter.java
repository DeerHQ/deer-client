package deer.client.app.widgets;

import deer.client.app.I18n;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.DataBufferInt;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.IOException;
import java.nio.file.Path;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelReader;
import javax.imageio.ImageIO;

/**
 * Scrive un'immagine PNG con {@code javax.imageio}, senza
 * {@code javafx.embed.swing}: i pixel passano da un {@link PixelReader} a
 * una {@link BufferedImage}.
 */
public final class PngWriter {
    private PngWriter() {}

    /**
     * I pixel ARGB di un'immagine, riga per riga.
     *
     * @param width la larghezza
     * @param height l'altezza
     * @param argb i pixel
     */
    public record Pixels(int width, int height, int[] argb) {}

    /**
     * I pixel dell'immagine. Si leggono sul thread JavaFX; comprimerli e
     * scriverli costa molto di più e si fa altrove ({@link #write(Pixels, Path)}).
     */
    public static Pixels pixels(Image image) throws IOException {
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        PixelReader reader = image.getPixelReader();
        if (reader == null) {
            throw new IOException(I18n.t("png.noPixels"));
        }
        int[] argb = new int[w * h];
        reader.getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w);
        return new Pixels(w, h, argb);
    }

    /** Scrive i pixel in {@code file}. Non sul thread JavaFX. */
    public static void write(Pixels pixels, Path file) throws IOException {
        write(pixels.width(), pixels.height(), pixels.argb(), file);
    }

    /** Scrive {@code w × h} pixel ARGB, riga per riga, in {@code file}. */
    static void write(int w, int h, int[] argb, Path file) throws IOException {
        if (w <= 0 || h <= 0 || argb.length < w * h) {
            throw new IOException(I18n.t("png.badSize", String.valueOf(w), String.valueOf(h)));
        }
        // Sui pixel che ci sono già: una copia in più di un'immagine grande sono centinaia di megabyte.
        ColorModel model = ColorModel.getRGBdefault();
        WritableRaster raster = Raster.createPackedRaster(new DataBufferInt(argb, w * h), w, h, w,
                new int[] {0xff0000, 0xff00, 0xff, 0xff000000}, null);
        BufferedImage img = new BufferedImage(model, raster, false, null);
        if (!ImageIO.write(img, "png", file.toFile())) {
            throw new IOException(I18n.t("png.noWriter"));
        }
    }
}
