package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PngWriterTest {
    @Test
    void scriveUnPngRileggibile(@TempDir Path dir) throws IOException {
        int[] argb = {0xffff0000, 0xff00ff00, 0x800000ff, 0x00000000, 0xffffffff, 0xff000000};
        Path file = dir.resolve("x.png");
        PngWriter.write(3, 2, argb, file);
        BufferedImage img = ImageIO.read(file.toFile());
        assertEquals(3, img.getWidth());
        assertEquals(2, img.getHeight());
        assertEquals(0xffff0000, img.getRGB(0, 0));
        assertEquals(0x800000ff, img.getRGB(2, 0));
        assertEquals(0xff000000, img.getRGB(2, 1));
    }

    @Test
    void rifiutaDimensioniSbagliate(@TempDir Path dir) {
        assertThrows(IOException.class, () -> PngWriter.write(0, 2, new int[0], dir.resolve("y.png")));
        assertThrows(IOException.class, () -> PngWriter.write(2, 2, new int[3], dir.resolve("z.png")));
    }
}
