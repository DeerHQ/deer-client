package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.Test;

/** Le misure di un'immagine si guardano prima di decomprimerla. */
class ImagePreviewTest {
    /** Un PNG di 10 per 10, che ne dichiara {@code side} per {@code side}. */
    private static byte[] png(int side) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB), "png", out));
        byte[] bytes = out.toByteArray();
        // La firma (8), la lunghezza (4) e il nome (4) del primo pezzo, poi larghezza e altezza.
        ByteBuffer.wrap(bytes).putInt(16, side).putInt(20, side);
        CRC32 crc = new CRC32();
        crc.update(bytes, 12, 17);
        ByteBuffer.wrap(bytes).putInt(29, (int) crc.getValue());
        return bytes;
    }

    private static byte[] gif(int side, int frames) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.prepareWriteSequence(null);
            for (int i = 0; i < frames; i++) {
                writer.writeToSequence(new IIOImage(new BufferedImage(side, side, BufferedImage.TYPE_BYTE_BINARY),
                        null, null), null);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    @Test
    void unPngPiccoloCheSiDichiaraEnormeNonSiLegge() throws Exception {
        assertEquals(new ImagePreview.Size(100, 1), ImagePreview.size(png(10)));
        byte[] liar = png(20_000);
        assertEquals(new ImagePreview.Size(400_000_000, 1), ImagePreview.size(liar));
        assertNull(ImagePreview.read(liar, () -> false));
    }

    @Test
    void diUnaGifSiContanoTuttiIFotogrammi() throws Exception {
        byte[] gif = gif(20, 3);
        assertEquals(new ImagePreview.Size(400, 3), ImagePreview.size(gif));
        // Lo schermo dichiarato, 5000 per 5000: JavaFX lo dà a ogni fotogramma.
        ByteBuffer.wrap(gif).putShort(6, Short.reverseBytes((short) 5000)).putShort(8, Short.reverseBytes((short) 5000));
        ImagePreview.Size size = ImagePreview.size(gif);
        assertEquals(new ImagePreview.Size(25_000_000, 3), size);
        assertFalse(size.wholeFits());
        assertTrue(new ImagePreview.Size(25_000_000, 2).wholeFits());
    }

    @Test
    void unaLetturaCheNonServePiuNonSiLegge() throws Exception {
        assertNull(ImagePreview.read(png(10), () -> true));
        assertEquals(-1, ImagePreview.size("niente".getBytes(StandardCharsets.US_ASCII)).pixels());
    }
}
