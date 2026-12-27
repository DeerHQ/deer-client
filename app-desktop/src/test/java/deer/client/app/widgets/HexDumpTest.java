package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HexDumpTest {
    @Test
    void scriveOffsetEsadecimaleEAscii() {
        String out = HexDump.dump("Hello\n".getBytes(StandardCharsets.US_ASCII), 1024);
        assertEquals("00000000  48 65 6c 6c 6f 0a                                 |Hello.|", out);
    }

    @Test
    void vaACapoOgniSediciByte() {
        byte[] data = new byte[20];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (0x41 + i);
        }
        String[] lines = HexDump.dump(data, 1024).split("\n");
        assertEquals(2, lines.length);
        assertEquals("00000000  41 42 43 44 45 46 47 48  49 4a 4b 4c 4d 4e 4f 50  |ABCDEFGHIJKLMNOP|", lines[0]);
        assertEquals("00000010  51 52 53 54                                       |QRST|", lines[1]);
    }

    @Test
    void troncaOltreIlMassimo() {
        String out = HexDump.dump(new byte[40], 16);
        assertEquals(2, out.split("\n").length);
        assertEquals("… +24", out.split("\n")[1]);
    }

    @Test
    void ilDumpVuotoEVuoto() {
        assertEquals("", HexDump.dump(new byte[0], 16));
    }

    @Test
    void laFormaCompattaETroncata() {
        assertEquals("0x00ff10", HexDump.compact(new byte[] {0, (byte) 0xff, 0x10}, 10));
        assertEquals("0x00ff…", HexDump.compact(new byte[] {0, (byte) 0xff, 0x10}, 2));
    }
}
