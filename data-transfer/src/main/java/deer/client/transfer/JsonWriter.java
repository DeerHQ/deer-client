package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.util.List;

/**
 * JSON (un array con una riga per elemento) e JSON Lines (un valore per riga di testo). Numeri e
 * boolean restano nativi; NaN e infiniti, che JSON non ammette, diventano stringhe; date in ISO
 * 8601; byte in esadecimale. Senza intestazione ogni riga è un array invece di un oggetto.
 */
final class JsonWriter extends TextRowWriter {

    private final boolean lines;
    private List<String> keys = List.of();
    private boolean first = true;

    JsonWriter(Writer out, ExportOptions options, boolean lines) {
        super(out, options);
        this.lines = lines;
    }

    @Override
    void writeStart() throws IOException {
        keys = uniqueLabels();
        if (!lines) {
            out.write("[");
        }
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        StringBuilder b = new StringBuilder();
        if (!lines) {
            b.append(first ? "\n  " : ",\n  ");
        }
        first = false;
        b.append(options.header() ? '{' : '[');
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                b.append(',');
            }
            if (options.header()) {
                string(b, keys.get(i));
                b.append(':');
            }
            value(b, values.get(i));
        }
        b.append(options.header() ? '}' : ']');
        if (lines) {
            b.append('\n');
        }
        out.write(b.toString());
    }

    @Override
    void writeEnd() throws IOException {
        if (!lines) {
            out.write(first ? "]\n" : "\n]\n");
        }
        super.writeEnd();
    }

    private void value(StringBuilder b, Object v) {
        switch (Values.kind(v)) {
            case NULL -> b.append("null");
            case NUMBER -> b.append(Values.number((Number) v));
            case BOOLEAN -> b.append(v);
            default -> string(b, Values.text(v, options.dateFormat()));
        }
    }

    /**
     * Una stringa JSON con escape completo: virgolette, barra rovesciata, caratteri di controllo,
     * separatori di riga Unicode, surrogati spaiati e caratteri che la codifica non sa scrivere.
     */
    private void string(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                case '\b' -> b.append("\\b");
                case '\f' -> b.append("\\f");
                default -> {
                    if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        int cp = Character.toCodePoint(c, s.charAt(i + 1));
                        if (encodable(cp)) {
                            b.append(c).append(s.charAt(i + 1));
                        } else {
                            unicode(b, c);
                            unicode(b, s.charAt(i + 1));
                        }
                        i++;
                    } else if (c < 0x20 || c == 0x7F || c == ' ' || c == ' ' || Character.isSurrogate(c)
                            || !encodable(c)) {
                        unicode(b, c);
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        b.append('"');
    }

    private static void unicode(StringBuilder b, char c) {
        b.append(String.format("\\u%04x", (int) c));
    }
}
