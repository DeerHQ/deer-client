package deer.client.app.sqleditor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * Trova la parentesi che corrisponde a quella accanto al cursore. Conta solo
 * le parentesi del codice: quelle dentro stringhe, commenti e identificatori
 * tra virgolette non valgono.
 *
 * <p>L'editor non rilegge tutto il testo a ogni movimento del cursore: chiede prima {@link #isBracket(char)}
 * per i due caratteri accanto al cursore, e poi cerca la compagna dentro la sola istruzione che contiene
 * la parentesi, con {@link #in(String, int, int, int, SqlFlavor)}.
 */
public final class BracketMatcher {
    /** Oltre questa lunghezza un testo, o un'istruzione, non si analizza a ogni movimento del cursore. */
    public static final int MAX_TEXT = 300_000;

    private static final String OPEN = "([{";
    private static final String CLOSE = ")]}";

    /**
     * Una coppia di parentesi.
     *
     * @param open posizione della parentesi aperta
     * @param close posizione della parentesi chiusa, o -1 se manca
     * @param matched vero se le due parentesi sono dello stesso tipo e la chiusa c'è
     */
    public record Pair(int open, int close, boolean matched) {}

    private BracketMatcher() {}

    /**
     * La coppia della parentesi subito prima del cursore o, se non c'è, di
     * quella subito dopo.
     *
     * @param text il testo
     * @param caret la posizione del cursore
     * @param flavor il dialetto
     * @return la coppia, vuota se accanto al cursore non c'è una parentesi del codice
     */
    public static Optional<Pair> at(String text, int caret, SqlFlavor flavor) {
        if (text.length() > MAX_TEXT) {
            return Optional.empty();
        }
        return in(text, 0, text.length(), caret, flavor);
    }

    /**
     * Vero se il carattere è una parentesi: se accanto al cursore non ce ne sono, non c'è nulla da cercare.
     *
     * @param c il carattere
     * @return vero per tonde, quadre e graffe
     */
    public static boolean isBracket(char c) {
        return OPEN.indexOf(c) >= 0 || CLOSE.indexOf(c) >= 0;
    }

    /**
     * Come {@link #at(String, int, SqlFlavor)}, ma legge solo un tratto del
     * testo: un'istruzione. La compagna si cerca lì dentro, e una parentesi
     * che si chiude in un'altra istruzione risulta senza compagna.
     *
     * @param text il testo intero
     * @param from l'inizio del tratto: l'inizio di un'istruzione
     * @param to la fine del tratto
     * @param caret la posizione del cursore nel testo intero
     * @param flavor il dialetto
     * @return la coppia, con le posizioni nel testo intero; vuota se accanto al cursore, nel
     *     tratto, non c'è una parentesi del codice, o se il tratto supera {@link #MAX_TEXT}
     */
    public static Optional<Pair> in(String text, int from, int to, int caret, SqlFlavor flavor) {
        if (from < 0 || to > text.length() || to - from > MAX_TEXT || caret < from || caret > to) {
            return Optional.empty();
        }
        List<Integer> brackets = codeBrackets(text, from, to, flavor);
        int before = Collections.binarySearch(brackets, caret - 1);
        int index = before >= 0 ? before : Collections.binarySearch(brackets, caret);
        if (index < 0) {
            return Optional.empty();
        }
        return Optional.of(match(text, brackets, index));
    }

    private static Pair match(String text, List<Integer> brackets, int index) {
        int at = brackets.get(index);
        char c = text.charAt(at);
        if (OPEN.indexOf(c) >= 0) {
            Deque<Character> stack = new ArrayDeque<>();
            for (int i = index + 1; i < brackets.size(); i++) {
                char d = text.charAt(brackets.get(i));
                if (OPEN.indexOf(d) >= 0) {
                    stack.push(d);
                } else if (stack.isEmpty()) {
                    return new Pair(at, brackets.get(i), OPEN.indexOf(c) == CLOSE.indexOf(d));
                } else {
                    stack.pop();
                }
            }
            return new Pair(at, -1, false);
        }
        Deque<Character> stack = new ArrayDeque<>();
        for (int i = index - 1; i >= 0; i--) {
            char d = text.charAt(brackets.get(i));
            if (CLOSE.indexOf(d) >= 0) {
                stack.push(d);
            } else if (stack.isEmpty()) {
                return new Pair(brackets.get(i), at, OPEN.indexOf(d) == CLOSE.indexOf(c));
            } else {
                stack.pop();
            }
        }
        return new Pair(-1, at, false);
    }

    /** Le posizioni, in ordine, delle parentesi del tratto fuori da stringhe, commenti e identificatori tra virgolette. */
    private static List<Integer> codeBrackets(String text, int from, int to, SqlFlavor flavor) {
        List<Integer> out = new ArrayList<>();
        SqlLexer.Cursor t = new SqlLexer(flavor).cursor(text, from);
        while (t.next() && t.start() < to) {
            switch (t.type()) {
                case STRING, COMMENT, QUOTED_IDENTIFIER -> {
                    // Le parentesi qui dentro sono testo.
                }
                default -> {
                    for (int i = t.start(); i < Math.min(t.end(), to); i++) {
                        if (isBracket(text.charAt(i))) {
                            out.add(i);
                        }
                    }
                }
            }
        }
        return out;
    }
}
