package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.CharsetEncoder;
import java.util.OptionalInt;

/** Base dei formati di testo: possiede il {@link Writer} e lo chiude. */
abstract class TextRowWriter extends AbstractRowWriter {

    protected final Writer out;
    private final CharsetEncoder encoder;

    TextRowWriter(Writer out, ExportOptions options) {
        super(options);
        this.out = out;
        this.encoder = options.charset().newEncoder();
    }

    @Override
    void writeEnd() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }

    /** Vero se la codifica scelta sa scrivere il carattere. */
    final boolean encodable(int codePoint) {
        return codePoint < 0x80 || encoder.canEncode(Character.toString(codePoint));
    }

    /** Il testo di un valore, con {@code nullText} per NULL. */
    final String text(Object value) {
        return value == null ? options.nullText() : Values.text(value, options.dateFormat());
    }

    /**
     * Escape per XML e HTML: entità per i caratteri speciali e riferimento numerico per quelli
     * che la codifica non sa scrivere.
     *
     * @param where la colonna, o il nome, da cui viene il testo
     * @throws IOException se il testo ha un carattere che XML 1.0 non ammette, nemmeno come riferimento: toglierlo
     *     renderebbe uguali due valori diversi
     */
    final String markup(String s, String where) throws IOException {
        OptionalInt outside = s.codePoints().filter(Values::outsideXml).findFirst();
        if (outside.isPresent()) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.XML_CHARACTER, where,
                    "U+%04X".formatted(outside.getAsInt())));
        }
        StringBuilder b = new StringBuilder(s.length() + 16);
        s.codePoints().forEach(cp -> {
            switch (cp) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                case '\r' -> b.append("&#13;");
                default -> {
                    if (encodable(cp)) {
                        b.appendCodePoint(cp);
                    } else {
                        b.append("&#x").append(Integer.toHexString(cp).toUpperCase(java.util.Locale.ROOT)).append(';');
                    }
                }
            }
        });
        return b.toString();
    }
}
