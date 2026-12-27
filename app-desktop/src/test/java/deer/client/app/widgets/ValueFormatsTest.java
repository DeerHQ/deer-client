package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ValueFormatsTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 0, 0};

    @Test
    void riconosceLeImmagini() {
        assertEquals("PNG", ValueFormats.imageFormat(PNG));
        assertEquals("JPEG", ValueFormats.imageFormat(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0}));
        assertEquals("GIF", ValueFormats.imageFormat("GIF89a....".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("BMP", ValueFormats.imageFormat("BM............".getBytes(StandardCharsets.US_ASCII)));
        assertNull(ValueFormats.imageFormat("ciao".getBytes(StandardCharsets.US_ASCII)));
        assertNull(ValueFormats.imageFormat(null));
    }

    @Test
    void sceglieLaModalitaMigliore() {
        assertEquals(ValueMode.TEXT, ValueFormats.detect("varchar", null));
        assertEquals(ValueMode.TEXT, ValueFormats.detect("varchar", "ciao"));
        assertEquals(ValueMode.JSON, ValueFormats.detect("text", " {\"a\": 1} "));
        assertEquals(ValueMode.JSON, ValueFormats.detect("jsonb", "42"));
        assertEquals(ValueMode.TEXT, ValueFormats.detect("text", "{non json"));
        assertEquals(ValueMode.XML, ValueFormats.detect("text", "<a><b/></a>"));
        assertEquals(ValueMode.TEXT, ValueFormats.detect("text", "<a>"));
        assertEquals(ValueMode.IMAGE, ValueFormats.detect("bytea", PNG));
        assertEquals(ValueMode.HEX, ValueFormats.detect("blob", new byte[] {1, 2, 3}));
        assertEquals(ValueMode.PDF, ValueFormats.detect("blob", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)));
        assertEquals(ValueMode.TEXT, ValueFormats.detect("clob", "%PDF-1.7"));
        assertEquals(ValueMode.JSON, ValueFormats.detect("json", "[1]".getBytes(StandardCharsets.UTF_8)));
        assertEquals(ValueMode.TEXT, ValueFormats.detect("integer", 42));
    }

    @Test
    void decodificaSoloUtf8Valido() {
        assertEquals("è", ValueFormats.decodeUtf8("è".getBytes(StandardCharsets.UTF_8)));
        assertNull(ValueFormats.decodeUtf8(new byte[] {(byte) 0xc3}));
        assertNull(ValueFormats.decodeUtf8(new byte[] {'a', 0}));
    }

    @Test
    void leDimensioniSonoLeggibili() {
        assertEquals("512 B", ValueFormats.humanSize(512, Locale.ITALIAN));
        assertEquals("2,0 KB", ValueFormats.humanSize(2048, Locale.ITALIAN));
        assertEquals("1.5 MB", ValueFormats.humanSize(1024 * 1536, Locale.ENGLISH));
        assertEquals("15 KB", ValueFormats.humanSize(15 * 1024, Locale.ENGLISH));
    }

    @Test
    void ilTestoDellaCellaStaSuUnaRiga() {
        assertNull(ValueFormats.cellText(null, 10));
        assertEquals("a⏎b⏎c", ValueFormats.cellText("a\r\nb\nc", 10));
        assertEquals("abc…", ValueFormats.cellText("abcdef", 3));
        assertEquals("0x0102", ValueFormats.cellText(new byte[] {1, 2}, 100));
        assertEquals("12", ValueFormats.cellText(12, 100));
    }

    @Test
    void ilTestoDelRecordHaUnaRigaPerCampo() {
        String out = ValueFormats.recordText(Arrays.asList("id", "nome", "foto", "note"),
                Arrays.asList(1, null, new byte[] {(byte) 0xab}, "a\tb\nc"));
        assertEquals("id\t1\nnome\tNULL\nfoto\t0xab\nnote\ta b c", out);
    }

    @Test
    void unPdfSiRiconosceDallaFirma() {
        byte[] pdf = "%PDF-1.7".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertEquals(true, ValueFormats.isPdf(pdf));
        assertEquals(ValueMode.PDF, ValueFormats.detect("blob", pdf));
        assertEquals(false, ValueFormats.isPdf("%PDF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        assertEquals(false, ValueFormats.isPdf("pdf %PDF-1.7".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        assertEquals(false, ValueFormats.isPdf(null));
    }

    /** Un binario letto dal database si copia intero, non come lo mostra la cella. */
    @Test
    void unBinarioCaricatoPerInteroSiCopiaIntero() {
        byte[] bytes = new byte[200];
        java.util.Arrays.fill(bytes, (byte) 0xab);
        var whole = new deer.client.engine.ValueFormatter.Binary(bytes, 200);
        String hex = "0x" + "ab".repeat(200);
        assertEquals(hex, ValueFormats.copyText(whole));
        assertEquals(hex, ValueFormats.copyText(bytes));
        assertEquals("foto\t" + hex, ValueFormats.recordText(List.of("foto"), List.of(whole)));
        var head = new deer.client.engine.ValueFormatter.Binary(bytes, 100_000);
        assertEquals(head.toString(), ValueFormats.copyText(head), "di un binario caricato in parte resta la dimensione");
        assertEquals("", ValueFormats.copyText(null));
        assertEquals("12", ValueFormats.copyText(12));
    }
}
