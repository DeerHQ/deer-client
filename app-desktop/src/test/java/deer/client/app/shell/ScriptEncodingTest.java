package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScriptEncodingTest {
    @Test
    void rileggereERiscrivereNonCambiaIByte() throws IOException {
        for (String name : List.of("UTF-8", "UTF-8 BOM", "UTF-16 LE BOM", "UTF-16 BE BOM", "windows-1252")) {
            byte[] bytes = ScriptEncoding.named(name).encode("select 'perché'\r\nfrom t\n");
            var read = ScriptEncoding.detect(bytes);
            assertArrayEquals(bytes, read.encoding().encode(read.text()), name);
        }
    }

    @Test
    void binarioECarattereMancanteSiRifiutano() {
        assertThrows(IOException.class, () -> ScriptEncoding.detect(new byte[] {1, 0, 0, 2, 0}));
        assertThrows(IOException.class, () -> ScriptEncoding.named("ISO-8859-1").encode("a\n€"));
    }
}
