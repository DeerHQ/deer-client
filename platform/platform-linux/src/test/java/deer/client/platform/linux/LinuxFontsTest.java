package deer.client.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinuxFontsTest {
    @Test
    void laConfigurazioneParteDaQuellaDelSistema(@TempDir Path dir) throws Exception {
        Path fonts = dir.resolve("a & b <c>");
        Path config = LinuxFonts.write(fonts, Path.of("/etc/fonts/fonts.conf"));
        assertTrue(Files.size(fonts.resolve("NotoEmoji.ttf")) > 1_000_000);
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        var xml = factory.newDocumentBuilder().parse(config.toFile());
        assertEquals("/etc/fonts/fonts.conf", xml.getElementsByTagName("include").item(0).getTextContent());
        assertEquals(fonts.toString(), xml.getElementsByTagName("dir").item(0).getTextContent());
        // La seconda volta i file restano quelli.
        var time = Files.getLastModifiedTime(fonts.resolve("NotoEmoji.ttf"));
        LinuxFonts.write(fonts, Path.of("/etc/fonts/fonts.conf"));
        assertEquals(time, Files.getLastModifiedTime(fonts.resolve("NotoEmoji.ttf")));
        try (var files = Files.list(fonts)) {
            assertEquals(List.of("NotoEmoji.ttf", "fonts.conf"),
                    files.map(f -> f.getFileName().toString()).sorted().toList());
        }
    }
}
