package deer.client.app.features;

import java.util.regex.Pattern;

/**
 * Un nome da cercare con i jolly: {@code *} vale qualsiasi sequenza, {@code ?}
 * un carattere. Senza jolly il testo si cerca dentro il nome, come in DBeaver;
 * con i jolly deve corrispondere al nome intero.
 */
public final class WildcardPattern {
    private final Pattern pattern;

    private WildcardPattern(Pattern pattern) {
        this.pattern = pattern;
    }

    /**
     * Il modello del testo scritto dall'utente.
     *
     * @param text il testo, con o senza jolly; vuoto corrisponde a tutto
     * @param caseSensitive vero per distinguere maiuscole e minuscole
     */
    public static WildcardPattern compile(String text, boolean caseSensitive) {
        String t = text == null ? "" : text.strip();
        boolean wildcards = t.indexOf('*') >= 0 || t.indexOf('?') >= 0;
        StringBuilder regex = new StringBuilder();
        if (!wildcards) {
            regex.append(".*");
        }
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '*' || c == '?') {
                if (!literal.isEmpty()) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(c == '*' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }
        if (!literal.isEmpty()) {
            regex.append(Pattern.quote(literal.toString()));
        }
        if (!wildcards) {
            regex.append(".*");
        }
        int flags = Pattern.DOTALL | (caseSensitive ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return new WildcardPattern(Pattern.compile(regex.toString(), flags));
    }

    /** Vero se il nome corrisponde. */
    public boolean matches(String name) {
        return name != null && pattern.matcher(name).matches();
    }
}
