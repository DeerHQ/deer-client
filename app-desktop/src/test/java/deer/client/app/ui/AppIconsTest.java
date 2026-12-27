package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AppIconsTest {

    private static int[] pngSize(byte[] data) {
        assertEquals((byte) 0x89, data[0], "PNG");
        int w = ((data[16] & 0xff) << 24) | ((data[17] & 0xff) << 16) | ((data[18] & 0xff) << 8) | (data[19] & 0xff);
        int h = ((data[20] & 0xff) << 24) | ((data[21] & 0xff) << 16) | ((data[22] & 0xff) << 8) | (data[23] & 0xff);
        return new int[] {w, h};
    }

    @Test
    void laFinestraHaLIconaInTutteLeMisure() throws Exception {
        for (int size : AppIcons.SIZES) {
            try (InputStream in = AppIcons.class.getResourceAsStream(AppIcons.resource(size))) {
                assertNotNull(in, "manca l'icona " + size);
                int[] wh = pngSize(in.readAllBytes());
                assertEquals(size, wh[0]);
                assertEquals(size, wh[1]);
            }
        }
    }

    @Test
    void iPacchettiHannoLeIconeDiOgniSistema() throws Exception {
        Path icons = Path.of("src/packaging/icons");
        byte[] icns = Files.readAllBytes(icons.resolve("deer-client.icns"));
        assertEquals("icns", new String(icns, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
        byte[] ico = Files.readAllBytes(icons.resolve("deer-client.ico"));
        assertEquals(0, ico[0]);
        assertEquals(1, ico[2], "tipo icona");
        assertTrue(ico[4] >= 5, "più misure nell'ico");
        assertEquals(512, pngSize(Files.readAllBytes(icons.resolve("deer-client.png")))[0]);
    }

    @Test
    void ilBundleMacDichiaraIlMinimoVeroDiMacOs() throws Exception {
        String plist = Files.readString(Path.of("src/packaging/macos/Info.plist"));
        assertTrue(plist.contains("<key>LSMinimumSystemVersion</key>\n  <string>11.0</string>"), plist);
        assertTrue(plist.contains("DEPLOY_BUNDLE_IDENTIFIER"), "resta un modello per jpackage");
        assertTrue(!plist.contains("<key>NSMicrophoneUsageDescription</key>"), "niente microfono");
    }
}
