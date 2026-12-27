package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class ValueViewerUtf8Test {
    private static final String TEXT = "Citt\u00e0 di Forl\u00ec, 23 \u20ac";

    @Test
    void invalidBytesAreRefused() {
        byte[] cp1252 = TEXT.getBytes(Charset.forName("windows-1252"));
        assertThrows(CharacterCodingException.class, () -> ValueViewer.utf8(cp1252));
        // L'ultimo carattere interrotto a metà.
        byte[] whole = "Forl\u00ec".getBytes(StandardCharsets.UTF_8);
        assertThrows(CharacterCodingException.class,
                () -> ValueViewer.utf8(Arrays.copyOf(whole, whole.length - 1)));
    }

    @Test
    void validTextIsReadAsItIs() throws CharacterCodingException {
        String text = "\ufeff" + TEXT + "\r\n\0\ufffd";
        assertEquals(text, ValueViewer.utf8(text.getBytes(StandardCharsets.UTF_8)));
    }
}
