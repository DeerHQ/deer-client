package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Ogni scelta di file passa da {@code FileDialogs}, che la fa partire dall'ultima cartella. */
class FileDialogsUseTest {
    private static final Pattern SHOW = Pattern.compile("\\bshow((Open|Save)(Multiple)?)?Dialog\\(");

    @Test
    void nessunaFinestraDiSceltaSiApreSenzaLAiutoComune() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<String> direct = files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> !f.endsWith("FileDialogs.java")).filter(f -> opens(f))
                    .map(f -> f.getFileName().toString()).sorted().toList();
            assertEquals(List.of(), direct);
        }
    }

    private static boolean opens(Path file) {
        try {
            return SHOW.matcher(Files.readString(file)).find();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
