package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Lexer SQL tollerante: non fallisce mai, e un costrutto non chiuso (una
 * stringa, un commento) arriva fino alla fine del testo. Copre commenti
 * {@code --} e annidati {@code /* *}{@code /}, stringhe con apice raddoppiato e
 * con un prefisso ({@code E}, {@code N}, {@code X}, {@code B}, {@code U&}),
 * numeri anche in base 2, 8 e 16 o con {@code _} tra le cifre, identificatori tra virgolette, parametri {@code ?}, {@code :nome} e
 * {@code $1}, e le varianti del {@link SqlFlavor}.
 */
public final class SqlLexer {
    private static final Pattern BATCH_COUNT = Pattern.compile("\\h+[0-9]+\\h*(?=--|/\\*|\\R|\\z)");
    private final SqlFlavor flavor;

    public SqlLexer(SqlFlavor flavor) {
        this.flavor = flavor;
    }

    public List<Token> tokenize(String text) {
        List<Token> tokens = new ArrayList<>();
        Cursor c = new Cursor(text, 0, true);
        while (c.next()) {
            tokens.add(new Token(c.type, c.start, c.end, text.substring(c.start, c.end)));
        }
        return tokens;
    }

    /** Cerca una riga GO con conteggio nell'intervallo di script da eseguire. */
    public boolean hasCountedBatchSeparator(String text, int from, int to) {
        if (!flavor.batches()) {
            return false;
        }
        Cursor token = cursor(text, from);
        while (token.next() && token.start() < to) {
            if (token.end() < to && token.end() - token.start() == 2
                    && text.regionMatches(true, token.start(), "GO", 0, 2)
                    && lineStartAt(text, token.start())
                    && BATCH_COUNT.matcher(text).region(token.end(), to).useTransparentBounds(true).lookingAt()) {
                return true;
            }
        }
        return false;
    }

    /**
     * I token di un testo uno alla volta, da una posizione in poi, senza
     * tenerli: gli stessi di {@link #tokenize(String)} da lì in avanti.
     *
     * @param text il testo intero
     * @param from da dove cominciare: l'inizio di un token
     * @return il cursore, prima del primo token
     */
    public Cursor cursor(String text, int from) {
        return new Cursor(text, from, lineStartAt(text, from));
    }

    /**
     * Vero se prima di {@code from}, sulla stessa riga, ci sono solo spazi: è
     * l'unica cosa che il lexer ricorda di ciò che ha già letto, e decide se
     * una barra da sola sulla riga chiude un blocco. Chi tiene i token di un
     * tratto di testo per ritrovarli altrove la mette nella chiave.
     *
     * @param text il testo intero
     * @param from una posizione nel testo
     * @return vero se un token che comincia lì è il primo della sua riga
     */
    public static boolean lineStartAt(String text, int from) {
        for (int i = from - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '\n') {
                return true;
            }
            if (!Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    /** Un lettore di token: {@link #next()} passa al successivo, gli altri metodi lo descrivono. */
    public final class Cursor {
        private final String text;
        private final int n;
        private int i;
        private boolean lineStart;
        private TokenType type;
        private int start;
        private int end;

        private Cursor(String text, int from, boolean lineStart) {
            this.text = text;
            this.n = text.length();
            this.i = from;
            this.lineStart = lineStart;
        }

        /** @return la categoria del token corrente */
        public TokenType type() {
            return type;
        }

        /** @return il primo carattere del token corrente */
        public int start() {
            return start;
        }

        /** @return la posizione dopo l'ultimo carattere del token corrente */
        public int end() {
            return end;
        }

        /** Nel divisore MySQL il separatore può essere attaccato a un identificatore, per esempio {@code END$$}. */
        boolean next(String delimiter) {
            if (delimiter == null) {
                return next();
            }
            if (text.startsWith(delimiter, i)) {
                start = i;
                i += delimiter.length();
                end = i;
                type = TokenType.SLASH_TERMINATOR;
                lineStart = false;
                return true;
            }
            if (!next()) {
                return false;
            }
            if (type != TokenType.STRING && type != TokenType.QUOTED_IDENTIFIER && type != TokenType.COMMENT) {
                int limit = end + Math.min(n - end, delimiter.length() - 1);
                int cut = text.indexOf(delimiter, start + 1, limit);
                if (cut >= 0) {
                    i = cut;
                    end = cut;
                }
            }
            return true;
        }

        /**
         * Passa al token successivo.
         *
         * @return falso se il testo è finito
         */
        public boolean next() {
            if (i >= n) {
                return false;
            }
            char c = text.charAt(i);
            start = i;
            if (Character.isWhitespace(c)) {
                while (i < n && Character.isWhitespace(text.charAt(i))) {
                    if (text.charAt(i) == '\n') {
                        lineStart = true;
                    }
                    i++;
                }
                type = TokenType.WHITESPACE;
                end = i;
                return true;
            } else if (c == '-' && peek(text, i + 1) == '-') {
                i = indexOrEnd(text, '\n', i);
                type = TokenType.COMMENT;
            } else if (c == '#' && flavor.hashComments()) {
                i = indexOrEnd(text, '\n', i);
                type = TokenType.COMMENT;
            } else if (c == '/' && peek(text, i + 1) == '*') {
                i = blockCommentEnd(text, i);
                type = TokenType.COMMENT;
            } else if (flavor.slashTerminator() && c == '/' && lineStart && restOfLineBlank(text, i + 1)) {
                i++;
                type = TokenType.SLASH_TERMINATOR;
            } else if (flavor.batches() && lineStart && batchSeparator(text, i)) {
                i += 2;
                type = TokenType.SLASH_TERMINATOR;
            } else if (flavor.qQuotes() && (c == 'q' || c == 'Q') && peek(text, i + 1) == '\'' && i + 2 < n) {
                i = qQuoteEnd(text, i);
                type = TokenType.STRING;
            } else if (c == '\'' || ("EeNnXxBb".indexOf(c) >= 0 && peek(text, i + 1) == '\'')) {
                boolean escapes = flavor.backslashEscapes() || (flavor.dollarQuotes() && (c == 'E' || c == 'e'));
                i = quotedEnd(text, c == '\'' ? i : i + 1, '\'', escapes);
                type = TokenType.STRING;
            } else if ((c == 'U' || c == 'u') && peek(text, i + 1) == '&' && unicodePrefix()
                    && (peek(text, i + 2) == '\'' || peek(text, i + 2) == '"')) {
                char quote = text.charAt(i + 2);
                i = quotedEnd(text, i + 2, quote, false);
                type = quote == '"' ? TokenType.QUOTED_IDENTIFIER : TokenType.STRING;
            } else if (c == '"') {
                // Dove valgono gli apici inversi, tra virgolette sta di solito una stringa.
                i = quotedEnd(text, i, '"', flavor.backslashEscapes() && flavor.backtickIdentifiers());
                type = TokenType.QUOTED_IDENTIFIER;
            } else if (c == '`' && flavor.backtickIdentifiers()) {
                i = quotedEnd(text, i, '`', false);
                type = TokenType.QUOTED_IDENTIFIER;
            } else if (c == '[' && flavor.bracketIdentifiers()) {
                i = quotedEnd(text, i, ']', false);
                type = TokenType.QUOTED_IDENTIFIER;
            } else if (c == '[' && flavor.backtickIdentifiers()) {
                i = indexOrEnd(text, ']', i + 1);
                i = Math.min(n, i + 1);
                type = TokenType.QUOTED_IDENTIFIER;
            } else if (c == '$' && flavor.dollarQuotes() && dollarTag(text, i) != null) {
                String tag = dollarTag(text, i);
                int close = text.indexOf(tag, i + tag.length());
                i = close < 0 ? n : close + tag.length();
                type = TokenType.STRING;
            } else if (c == '$' && Character.isDigit(peek(text, i + 1))) {
                i++;
                while (i < n && Character.isDigit(text.charAt(i))) {
                    i++;
                }
                type = TokenType.PARAMETER;
            } else if (c == '?') {
                i++;
                type = TokenType.PARAMETER;
            } else if (c == ':' && isIdentifierStart(peek(text, i + 1)) && peek(text, i - 1) != ':') {
                i++;
                while (i < n && isIdentifierPart(text.charAt(i))) {
                    i++;
                }
                type = TokenType.PARAMETER;
            } else if (Character.isDigit(c) || (c == '.' && Character.isDigit(peek(text, i + 1)))) {
                i = numberEnd(text, i);
                type = TokenType.NUMBER;
            } else if (isIdentifierStart(c) || foreignLetter(c)) {
                while (i < n && (isIdentifierPart(text.charAt(i)) || foreignLetter(text.charAt(i))) && !hashAfterName(text, i)) {
                    i++;
                }
                type = SqlKeywords.isKeyword(text.substring(start, i)) ? TokenType.KEYWORD : TokenType.IDENTIFIER;
            } else if (c == ';') {
                i++;
                type = TokenType.SEMICOLON;
            } else if ("+-*/%=<>!|&^~,.()[]{}:@#".indexOf(c) >= 0) {
                i++;
                type = TokenType.OPERATOR;
            } else {
                i++;
                type = TokenType.UNKNOWN;
            }
            lineStart = false;
            end = i;
            return true;
        }
    }

    /** Le stringhe {@code U&'...'} dello standard: in MySQL e SQLite è una colonna {@code u} con l'operatore &. */
    private boolean unicodePrefix() {
        return !flavor.backtickIdentifiers() && !flavor.slashTerminator();
    }

    /** Vero se il {@code #} attaccato a un nome non ne fa parte: un commento, o {@code #>}, {@code #>>} e {@code #-}. */
    private boolean hashAfterName(String text, int i) {
        if (text.charAt(i) != '#') {
            return false;
        }
        char next = peek(text, i + 1);
        return flavor.hashComments() || (flavor.dollarQuotes() && (next == '>' || next == '-'));
    }

    private static char peek(String text, int i) {
        return i >= 0 && i < text.length() ? text.charAt(i) : '\0';
    }

    private static int indexOrEnd(String text, char c, int from) {
        int at = text.indexOf(c, from);
        return at < 0 ? text.length() : at;
    }

    private static int blockCommentEnd(String text, int i) {
        int depth = 0;
        int n = text.length();
        while (i < n) {
            if (text.startsWith("/*", i)) {
                depth++;
                i += 2;
            } else if (text.startsWith("*/", i)) {
                depth--;
                i += 2;
                if (depth == 0) {
                    return i;
                }
            } else {
                i++;
            }
        }
        return n;
    }

    /**
     * Fine di un testo tra {@code quote}, dove la quota raddoppiata è un carattere; con
     * {@code escapes} lo è anche la quota dopo una barra inversa.
     */
    private static int quotedEnd(String text, int open, char quote, boolean escapes) {
        int i = open + 1;
        int n = text.length();
        while (i < n) {
            if (escapes && text.charAt(i) == '\\') {
                i = Math.min(n, i + 2);
                continue;
            }
            if (text.charAt(i) == quote) {
                if (peek(text, i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return n;
    }

    private static int qQuoteEnd(String text, int i) {
        char open = text.charAt(i + 2);
        char close = switch (open) {
            case '[' -> ']';
            case '(' -> ')';
            case '{' -> '}';
            case '<' -> '>';
            default -> open;
        };
        int at = text.indexOf(close + "'", i + 3);
        return at < 0 ? text.length() : at + 2;
    }

    private static String dollarTag(String text, int i) {
        int j = i + 1;
        while (j < text.length() && (Character.isLetterOrDigit(text.charAt(j)) || text.charAt(j) == '_')) {
            j++;
        }
        if (j < text.length() && text.charAt(j) == '$' && (j == i + 1 || !Character.isDigit(text.charAt(i + 1)))) {
            return text.substring(i, j + 1);
        }
        return null;
    }

    private static int numberEnd(String text, int i) {
        int n = text.length();
        int radix = text.charAt(i) != '0' ? 10 : switch (peek(text, i + 1)) {
            case 'x', 'X' -> 16;
            case 'o', 'O' -> 8;
            case 'b', 'B' -> 2;
            default -> 10;
        };
        if (radix != 10) {
            int end = digitsEnd(text, i + 2, radix);
            if (end > i + 2) {
                return end;
            }
        }
        while (i < n && (Character.isDigit(text.charAt(i)) || text.charAt(i) == '.')) {
            i = text.charAt(i) == '.' ? i + 1 : digitsEnd(text, i, 10);
        }
        if (i < n && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < n && (text.charAt(j) == '+' || text.charAt(j) == '-')) {
                j++;
            }
            if (j < n && Character.isDigit(text.charAt(j))) {
                i = digitsEnd(text, j, 10);
            }
        }
        return i;
    }

    /** Fine delle cifre in una base, anche separate da un {@code _}: {@code 1_000}, {@code 0x_ff}. */
    private static int digitsEnd(String text, int i, int radix) {
        while (Character.digit(peek(text, i), radix) >= 0
                || (peek(text, i) == '_' && Character.digit(peek(text, i + 1), radix) >= 0)) {
            i++;
        }
        return i;
    }

    /** Vero se in {@code i} c'è un {@code GO} da solo sulla riga, al più con un commento dopo. */
    private static boolean batchSeparator(String text, int i) {
        if (!text.regionMatches(true, i, "GO", 0, 2)) {
            return false;
        }
        int j = i + 2;
        while (j < text.length() && text.charAt(j) != '\n' && Character.isWhitespace(text.charAt(j))) {
            j++;
        }
        return j == text.length() || text.charAt(j) == '\n' || text.startsWith("--", j);
    }

    private static boolean restOfLineBlank(String text, int i) {
        while (i < text.length() && text.charAt(i) != '\n') {
            if (!Character.isWhitespace(text.charAt(i))) {
                return false;
            }
            i++;
        }
        return true;
    }

    /** Dove ci sono le stringhe tra dollari ogni carattere non ASCII fa parte di un nome: {@code a€$$} è un nome. */
    private boolean foreignLetter(char c) {
        return c > 0x7F && flavor.dollarQuotes();
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }
}
