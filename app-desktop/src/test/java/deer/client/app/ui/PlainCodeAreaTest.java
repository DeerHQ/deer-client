package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PlainCodeAreaTest {
    private static final Pattern BARE = Pattern.compile("new (CodeArea|StyleClassedTextArea|InlineCssTextArea)\\(");

    /** Una CodeArea senza PlainCodeArea su Linux non incolla ciò che ha copiato. */
    @Test
    void nessunaAreaDiCodiceCopiaAncheIColori() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<String> bare = files.filter(p -> p.toString().endsWith(".java")).filter(p -> {
                try {
                    return BARE.matcher(Files.readString(p)).find();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).map(p -> p.getFileName().toString()).sorted().toList();
            assertEquals(List.of(), bare);
        }
    }
}
