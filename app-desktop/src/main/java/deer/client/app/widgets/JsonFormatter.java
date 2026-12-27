package deer.client.app.widgets;

import deer.client.app.I18n;

/**
 * Un piccolo parser JSON (RFC 8259) che controlla il testo e lo riscrive
 * indentato. Numeri e stringhe si copiano come sono scritti, con le loro
 * sequenze di escape: il pretty-print cambia solo gli spazi.
 */
public final class JsonFormatter {
    /** Profondità massima di oggetti e array annidati. */
    public static final int MAX_DEPTH = 512;

    private final String src;
    private final StringBuilder out;
    private final String indentUnit;
    private int pos;

    private JsonFormatter(String src, int indent) {
        this.src = src;
        this.out = new StringBuilder(src.length() + src.length() / 4);
        this.indentUnit = " ".repeat(Math.max(0, indent));
    }

    /** Errore di sintassi JSON, con la posizione (in caratteri) dove il parser si è fermato. */
    public static final class JsonException extends Exception {
        private static final long serialVersionUID = 1L;
        private final int position;

        JsonException(String message, int position) {
            super(I18n.t("json.position", message, String.valueOf(position)));
            this.position = position;
        }

        /** Posizione dell'errore nel testo, contata da 0. */
        public int position() {
            return position;
        }
    }

    /**
     * Riscrive il JSON indentato di {@code indent} spazi per livello; con
     * {@code indent <= 0} lo scrive compatto, su una riga.
     *
     * @throws JsonException se il testo non è JSON valido
     */
    public static String prettyPrint(String json, int indent) throws JsonException {
        JsonFormatter f = new JsonFormatter(json, indent);
        f.skipWs();
        f.value(0);
        f.skipWs();
        if (f.pos < json.length()) {
            throw new JsonException(I18n.t("json.trailing"), f.pos);
        }
        return f.out.toString();
    }

    /** Il JSON senza spazi superflui. */
    public static String minify(String json) throws JsonException {
        return prettyPrint(json, 0);
    }

    /** Vero se il testo è un valore JSON valido. */
    public static boolean isValid(String json) {
        try {
            prettyPrint(json, 0);
            return true;
        } catch (JsonException e) {
            return false;
        }
    }

    private void newline(int depth) {
        if (indentUnit.isEmpty()) {
            return;
        }
        out.append('\n');
        for (int i = 0; i < depth; i++) {
            out.append(indentUnit);
        }
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pos++;
            } else {
                break;
            }
        }
    }

    private JsonException error(String message) {
        return new JsonException(message, pos);
    }

    private void value(int depth) throws JsonException {
        if (pos >= src.length()) {
            throw error(I18n.t("json.unexpectedEnd"));
        }
        char c = src.charAt(pos);
        switch (c) {
            case '{' -> object(depth);
            case '[' -> array(depth);
            case '"' -> string();
            case 't' -> literal("true");
            case 'f' -> literal("false");
            case 'n' -> literal("null");
            default -> {
                if (c == '-' || c >= '0' && c <= '9') {
                    number();
                } else {
                    throw error(I18n.t("json.unexpectedChar", String.valueOf(c)));
                }
            }
        }
    }

    private void object(int depth) throws JsonException {
        if (depth >= MAX_DEPTH) {
            throw error(I18n.t("json.tooDeep"));
        }
        pos++;
        out.append('{');
        skipWs();
        if (peek() == '}') {
            pos++;
            out.append('}');
            return;
        }
        while (true) {
            newline(depth + 1);
            skipWs();
            if (peek() != '"') {
                throw error(I18n.t("json.propertyName"));
            }
            string();
            skipWs();
            if (peek() != ':') {
                throw error(I18n.t("json.expectedColon"));
            }
            pos++;
            out.append(indentUnit.isEmpty() ? ":" : ": ");
            skipWs();
            value(depth + 1);
            skipWs();
            char c = peek();
            if (c == ',') {
                pos++;
                out.append(',');
                skipWs();
            } else if (c == '}') {
                pos++;
                newline(depth);
                out.append('}');
                return;
            } else {
                throw error(I18n.t("json.expectedCommaBrace"));
            }
        }
    }

    private void array(int depth) throws JsonException {
        if (depth >= MAX_DEPTH) {
            throw error(I18n.t("json.tooDeep"));
        }
        pos++;
        out.append('[');
        skipWs();
        if (peek() == ']') {
            pos++;
            out.append(']');
            return;
        }
        while (true) {
            newline(depth + 1);
            skipWs();
            value(depth + 1);
            skipWs();
            char c = peek();
            if (c == ',') {
                pos++;
                out.append(',');
                skipWs();
            } else if (c == ']') {
                pos++;
                newline(depth);
                out.append(']');
                return;
            } else {
                throw error(I18n.t("json.expectedCommaBracket"));
            }
        }
    }

    private char peek() {
        return pos < src.length() ? src.charAt(pos) : '\0';
    }

    private void string() throws JsonException {
        int start = pos;
        pos++;
        while (true) {
            if (pos >= src.length()) {
                pos = start;
                throw error(I18n.t("json.unclosedString"));
            }
            char c = src.charAt(pos);
            if (c == '"') {
                pos++;
                break;
            }
            if (c < 0x20) {
                throw error(I18n.t("json.controlChar"));
            }
            if (c == '\\') {
                pos++;
                char e = peek();
                switch (e) {
                    case '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> pos++;
                    case 'u' -> {
                        pos++;
                        for (int i = 0; i < 4; i++) {
                            if (Character.digit(peek(), 16) < 0) {
                                throw error(I18n.t("json.badUnicode"));
                            }
                            pos++;
                        }
                    }
                    default -> throw error(I18n.t("json.badEscape"));
                }
            } else {
                pos++;
            }
        }
        out.append(src, start, pos);
    }

    private void number() throws JsonException {
        int start = pos;
        if (peek() == '-') {
            pos++;
        }
        if (peek() == '0') {
            pos++;
        } else if (peek() >= '1' && peek() <= '9') {
            digits();
        } else {
            throw error(I18n.t("json.badNumber"));
        }
        if (peek() == '.') {
            pos++;
            if (!isDigit(peek())) {
                throw error(I18n.t("json.digitsAfterPoint"));
            }
            digits();
        }
        if (peek() == 'e' || peek() == 'E') {
            pos++;
            if (peek() == '+' || peek() == '-') {
                pos++;
            }
            if (!isDigit(peek())) {
                throw error(I18n.t("json.badExponent"));
            }
            digits();
        }
        out.append(src, start, pos);
    }

    private void digits() {
        while (isDigit(peek())) {
            pos++;
        }
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private void literal(String word) throws JsonException {
        if (!src.startsWith(word, pos)) {
            throw error(I18n.t("json.badValue"));
        }
        pos += word.length();
        out.append(word);
    }
}
