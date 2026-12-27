package deer.client.db;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

/**
 * I caratteri di controllo dentro l'SQL che si legge, si copia o si apre in un editor. Un'area di testo li toglie, e
 * un editor cambia un ritorno a capo {@code CR} in {@code LF}: il letterale diventerebbe un altro valore, e con lui
 * la riga che l'istruzione tocca. Qui si scrivono con caratteri che si vedono.
 */
public final class ControlCharacters {
    /** Oltre questi pezzi un'unione si divide in due: SQLite non legge più di 1.000 operatori in fila. */
    private static final int IN_A_ROW = 200;

    private ControlCharacters() {}

    /** Se il testo ha un carattere che un'area di testo o un editor non conserva. */
    public static boolean in(String text) {
        return text.chars().anyMatch(ControlCharacters::is);
    }

    /** L'a capo {@code LF} e la tabulazione restano come sono: ogni area di testo li tiene. */
    private static boolean is(int c) {
        return c < ' ' && c != '\n' && c != '\t' || c == 0x7F;
    }

    /** Il testo con ogni carattere di controllo scritto da {@code escape}, che riceve il suo codice. */
    public static String escaped(String text, IntFunction<String> escape) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        text.chars().forEach(c -> {
            if (is(c)) {
                out.append(escape.apply(c));
            } else {
                out.append((char) c);
            }
        });
        return out.toString();
    }

    /**
     * Il testo diviso ai caratteri di controllo: ogni tratto scritto da {@code literal}, ogni carattere di controllo
     * da {@code control}, che riceve il suo codice.
     */
    public static List<String> pieces(String text, UnaryOperator<String> literal, IntFunction<String> control) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i < text.length() && !is(text.charAt(i))) {
                continue;
            }
            if (i > start) {
                out.add(literal.apply(text.substring(start, i)));
            }
            if (i < text.length()) {
                out.add(control.apply(text.charAt(i)));
            }
            start = i + 1;
        }
        return out;
    }

    /**
     * Un'istruzione per un elenco o un'anteprima che non può fermarsi, con i valori scritti da
     * {@link DatabasePlugin#shownLiteral}. Se un valore non si può scrivere senza cambiarlo diventa un commento, con i
     * caratteri di controllo come {@code \\u000D}: si legge, ma copiata non tocca un'altra riga.
     *
     * @param statement scrive l'istruzione con la funzione dei letterali che riceve
     */
    public static String statement(DatabasePlugin plugin,
            Function<BiFunction<Object, Integer, String>, String> statement) {
        try {
            return statement.apply(plugin::shownLiteral);
        } catch (IllegalArgumentException e) {
            return SqlComment.text(escaped(statement.apply((value, type) -> value == null ? "NULL"
                    : "'" + value.toString().replace("'", "''") + "'"), "\\u%04X"::formatted));
        }
    }

    /** I pezzi uniti da un operatore, per esempio {@code 'a' || CHR(13) || 'b'}. */
    public static String joined(List<String> pieces, String operator) {
        if (pieces.size() <= IN_A_ROW) {
            return String.join(operator, pieces);
        }
        int half = pieces.size() / 2;
        return "(" + joined(pieces.subList(0, half), operator) + ")" + operator + "("
                + joined(pieces.subList(half, pieces.size()), operator) + ")";
    }
}
