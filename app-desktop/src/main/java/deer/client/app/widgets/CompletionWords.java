package deer.client.app.widgets;

/**
 * Regole sulle parole per il completamento: che cosa è un identificatore,
 * dove comincia quello sotto il cursore, quando aprire le proposte da sole.
 */
final class CompletionWords {
    private CompletionWords() {}

    /** Lettere, cifre, {@code _} e {@code $}: i caratteri di un identificatore SQL senza virgolette. */
    static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /**
     * Inizio dell'identificatore che finisce in {@code caret}: {@code caret}
     * stesso se prima del cursore non c'è un identificatore.
     */
    static int identifierStart(CharSequence text, int caret) {
        int i = Math.min(caret, text.length());
        while (i > 0 && isIdentifierPart(text.charAt(i - 1))) {
            i--;
        }
        return i;
    }

    /** Vero se tra {@code from} e {@code to} ci sono solo caratteri di identificatore. */
    static boolean onlyIdentifier(CharSequence text, int from, int to) {
        if (from < 0 || to > text.length() || from > to) {
            return false;
        }
        for (int i = from; i < to; i++) {
            if (!isIdentifierPart(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Vero se le proposte vanno aperte da sole: subito dopo un punto, oppure
     * quando l'identificatore prima del cursore ha almeno {@code minChars}
     * caratteri e non comincia con una cifra.
     */
    static boolean shouldAutoActivate(CharSequence text, int caret, int minChars) {
        if (caret <= 0 || caret > text.length()) {
            return false;
        }
        char before = text.charAt(caret - 1);
        if (before == '.') {
            return true;
        }
        if (caret < text.length() && isIdentifierPart(text.charAt(caret))) {
            return false;
        }
        int start = identifierStart(text, caret);
        return caret - start >= Math.max(1, minChars) && !Character.isDigit(text.charAt(start));
    }
}
