package deer.client.sqltools;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cerca un testo nel sorgente di un oggetto o di uno script: testo semplice o
 * espressione regolare, parola intera, maiuscole, e se serve senza guardare
 * commenti e testi fra apici.
 */
public final class SourceMatcher {

    /**
     * @param text che cosa cercare
     * @param regex {@code text} è un'espressione regolare
     */
    public record Options(String text, boolean regex, boolean wholeWord, boolean caseSensitive, boolean skipComments,
            boolean skipStrings) {}

    /**
     * Una riga che contiene il testo.
     *
     * @param line numero della riga, da 1
     * @param start primo carattere trovato, nel sorgente
     * @param end posizione dopo l'ultimo
     * @param context la riga, senza spazi ai lati
     */
    public record Match(int line, int start, int end, String context) {}

    private static final String WORD = "[\\p{L}\\p{N}_$#]";
    /** Prende il posto di ciò che non si guarda: nessun testo cercato lo contiene. */
    private static final char HIDDEN = '\u0000';

    private final Options options;
    private final Pattern pattern;

    /** @throws java.util.regex.PatternSyntaxException se l'espressione regolare è sbagliata */
    public SourceMatcher(Options options) {
        this.options = options;
        String body = options.regex() ? options.text() : Pattern.quote(options.text());
        if (options.wholeWord()) {
            body = "(?<!" + WORD + ")(?:" + body + ")(?!" + WORD + ")";
        }
        int flags = Pattern.MULTILINE | (options.caseSensitive() ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        this.pattern = Pattern.compile(body, flags);
    }

    /** Le righe del sorgente che contengono il testo, una volta ciascuna. */
    public List<Match> find(String source, SqlFlavor flavor, BooleanSupplier cancelled) {
        String text = source.replace("\r\n", "\n").replace('\r', '\n');
        String looked = options.skipComments() || options.skipStrings() ? masked(text, flavor) : text;
        List<Match> out = new ArrayList<>();
        Matcher m = pattern.matcher(new Stoppable(looked, cancelled));
        int line = 1;
        int counted = 0;
        int lastLine = 0;
        while (!cancelled.getAsBoolean() && m.find()) {
            if (m.end() == m.start()) {
                continue;
            }
            for (; counted < m.start(); counted++) {
                if (text.charAt(counted) == '\n') {
                    line++;
                }
            }
            if (line == lastLine) {
                continue;
            }
            lastLine = line;
            int from = text.lastIndexOf('\n', m.start() - 1) + 1;
            if (m.start() == 0) {
                from = 0;
            }
            int to = text.indexOf('\n', m.start());
            out.add(new Match(line, m.start(), m.end(),
                    text.substring(from, to < 0 ? text.length() : to).strip()));
        }
        return out;
    }

    private String masked(String text, SqlFlavor flavor) {
        char[] out = text.toCharArray();
        mask(text, 0, new SqlLexer(flavor), out);
        return new String(out);
    }

    private void mask(String text, int offset, SqlLexer lexer, char[] out) {
        String previous = "";
        for (Token t : lexer.tokenize(text)) {
            if (t.type() == TokenType.STRING && t.text().startsWith("$")
                    && (previous.equalsIgnoreCase("AS") || previous.equalsIgnoreCase("DO"))) {
                // Il corpo di una funzione fra dollari è codice, non un testo.
                int open = t.text().indexOf('$', 1) + 1;
                int close = t.text().length() >= 2 * open && t.text().endsWith(t.text().substring(0, open))
                        ? t.text().length() - open : t.text().length();
                mask(t.text().substring(open, close), offset + t.start() + open, lexer, out);
            } else if (t.type() == TokenType.COMMENT && options.skipComments()
                    || t.type() == TokenType.STRING && options.skipStrings()) {
                for (int i = t.start(); i < t.end(); i++) {
                    if (text.charAt(i) != '\n') {
                        out[offset + i] = HIDDEN;
                    }
                }
            }
            if (t.significant()) {
                previous = t.text();
            }
        }
    }

    /** Fa smettere anche un'espressione regolare che non finisce, quando la ricerca è annullata. */
    private record Stoppable(CharSequence text, BooleanSupplier cancelled) implements CharSequence {
        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if ((index & 1023) == 0 && cancelled.getAsBoolean()) {
                throw new java.util.concurrent.CancellationException();
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return text.subSequence(start, end);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
