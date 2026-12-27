package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** La vista a testo: il margine generale delle liste non taglia le righe. */
class RigheDelTestoTest {
    @Test
    void leRigheDelTestoNonHannoMargineSopraESotto() throws IOException {
        try (var in = getClass().getResourceAsStream("/deer/client/app/features.css")) {
            String css = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(Pattern.compile("\\.text-results \\.text-results-area \\.list-cell \\{\\s*-fx-padding: 0 8 0 8;")
                    .matcher(css).find());
        }
    }
}
