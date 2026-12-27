package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VisualCheckTest {
    @TempDir
    Path dir;

    private static BufferedImage image(int w, int h, int rgb) {
        BufferedImage i = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                i.setRGB(x, y, rgb);
            }
        }
        return i;
    }

    @Test
    void piccoleDifferenzeDiColoreNonContano() throws IOException {
        VisualCheck.Result r = VisualCheck.compare(image(100, 100, 0x808080), image(100, 100, 0x888888),
                dir.resolve("diff.png"));
        assertTrue(r.passed());
        assertEquals(0, r.different());
        assertFalse(Files.exists(dir.resolve("diff.png")));
    }

    @Test
    void pochiPixelDiversiPassanoMoltiNoEScrivonoLImmagineDelleDifferenze() throws IOException {
        BufferedImage actual = image(100, 100, 0xffffff);
        for (int i = 0; i < 50; i++) {
            actual.setRGB(i, 0, 0x000000);
        }
        assertTrue(VisualCheck.compare(image(100, 100, 0xffffff), actual, dir.resolve("a.png")).passed());
        for (int i = 0; i < 100; i++) {
            actual.setRGB(i, 1, 0x000000);
        }
        VisualCheck.Result r = VisualCheck.compare(image(100, 100, 0xffffff), actual, dir.resolve("b.png"));
        assertFalse(r.passed());
        assertEquals(150, r.different());
        assertEquals(0xff0000, VisualCheck.read(dir.resolve("b.png")).getRGB(0, 1) & 0xffffff);
    }

    @Test
    void dimensioniDiverseNonPassano() throws IOException {
        VisualCheck.Result r = VisualCheck.compare(image(10, 10, 0), image(10, 11, 0), null);
        assertTrue(r.sizeMismatch());
        assertFalse(r.passed());
    }
}
