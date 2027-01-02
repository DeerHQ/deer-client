package deer.client.transfer;

import com.fasterxml.jackson.core.JsonFactory;
import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.io.Writer;
import java.sql.Types;
import java.util.List;

/**
 * JSON (un array con una riga per elemento) e JSON Lines (un valore per riga di testo). Numeri e
 * boolean restano nativi; NaN e infiniti, che JSON non ammette, diventano stringhe; date in ISO
 * 8601; byte in esadecimale. Senza intestazione ogni riga è un array invece di un oggetto.
 */
final class JsonWriter extends TextRowWriter {

    private static final JsonFactory JSON = new JsonFactory();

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
            String composed = composed(columns.get(i), values.get(i));
            if (composed == null) {
                value(b, values.get(i));
            } else {
                b.append(composed);
            }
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

    /** Un valore composto che è già JSON resta struttura, non diventa una stringa; {@code null} per gli altri. */
    private static String composed(ColumnInfo column, Object v) {
        int type = column.jdbcType();
        // -10 è il cursore di Oracle.
        if (!(v instanceof String s) || type != Types.STRUCT && type != Types.ARRAY && type != Types.REF_CURSOR
                && type != -10 || !s.startsWith("[") && !s.startsWith("{\"")) {
            return null;
        }
        try (var in = JSON.createParser(s)) {
            int depth = 0;
            for (var t = in.nextToken(); t != null; t = in.nextToken()) {
                depth += t.isStructStart() ? 1 : t.isStructEnd() ? -1 : 0;
                if (depth == 0) {
                    return in.nextToken() == null ? s : null;
                }
            }
            return null;
        } catch (IOException e) {
            return null;
        }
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
