package deer.client.app.grid;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Trova e sostituisci nelle righe caricate della griglia. Le corrispondenze
 * sono celle, nell'ordine in cui si leggono: riga per riga, colonna per
 * colonna. La sostituzione restituisce il testo nuovo della cella, che
 * diventa una modifica in sospeso come quella di «Modifica in blocco».
 *
 * @param text il testo cercato
 * @param regex vero se è un'espressione regolare
 * @param matchCase vero per distinguere maiuscole e minuscole
 * @param wholeCell vero se deve corrispondere tutta la cella
 */
public record GridFind(String text, boolean regex, boolean matchCase, boolean wholeCell) {

    /**
     * Una cella che corrisponde.
     *
     * @param row la posizione della riga tra quelle mostrate
     * @param column la colonna del risultato
     */
    public record Match(int row, int column) {}

    /** Normalizza il testo mancante. */
    public GridFind {
        text = text == null ? "" : text;
    }

    /** Vero se non c'è niente da cercare. */
    public boolean isEmpty() {
        return text.isEmpty();
    }

    /**
     * Il motivo per cui la ricerca non è valida, o {@code null}: per ora solo
     * un'espressione regolare scritta male.
     */
    public String problem() {
        try {
            pattern();
            return null;
        } catch (PatternSyntaxException e) {
            return e.getDescription();
        }
    }

    private Pattern pattern() {
        int flags = matchCase ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        String body = regex ? text : Pattern.quote(text);
        return Pattern.compile(wholeCell ? "^(?:" + body + ")$" : body, flags);
    }

    /** Vero se il valore della cella corrisponde. I {@code NULL} non corrispondono mai. */
    public boolean matches(Object value) {
        if (isEmpty() || value == null || GridValues.isBinary(value)) {
            return false;
        }
        String s = GridValues.text(value);
        if (!regex && !wholeCell) {
            return matchCase ? s.contains(text) : s.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
        }
        return pattern().matcher(s).find();
    }

    /**
     * Le celle che corrispondono.
     *
     * @param rows le righe, con i valori come si vedono
     * @param columns le colonne in cui cercare, nell'ordine in cui si vedono
     */
    public List<Match> find(List<? extends List<?>> rows, List<Integer> columns) {
        return find(rows, columns, 0);
    }

    /**
     * Le celle che corrispondono in un tratto delle righe mostrate: per
     * cercare solo nella pagina appena arrivata in fondo.
     *
     * @param rows le righe del tratto, con i valori come si vedono
     * @param columns le colonne in cui cercare, nell'ordine in cui si vedono
     * @param firstRow la posizione, tra le righe mostrate, della prima riga del tratto
     */
    public List<Match> find(List<? extends List<?>> rows, List<Integer> columns, int firstRow) {
        List<Match> out = new ArrayList<>();
        if (isEmpty() || problem() != null) {
            return out;
        }
        for (int r = 0; r < rows.size(); r++) {
            List<?> row = rows.get(r);
            for (int c : columns) {
                if (c < row.size() && matches(row.get(c))) {
                    out.add(new Match(firstRow + r, c));
                }
            }
        }
        return out;
    }

    /** Un testo nuovo che non vale con l'espressione cercata: nomina un gruppo che non c'è, o finisce con «$». */
    public static final class InvalidReplacementException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        InvalidReplacementException(RuntimeException cause) {
            super(cause.getMessage(), cause);
        }
    }

    /**
     * Il testo della cella con le corrispondenze sostituite da {@code replacement}.
     *
     * @throws InvalidReplacementException se {@code replacement} non vale con questa espressione
     */
    public String replace(Object value, String replacement) {
        String s = GridValues.text(value);
        Matcher m = pattern().matcher(s);
        String r = replacement == null ? "" : replacement;
        try {
            return m.replaceAll(regex ? r : Matcher.quoteReplacement(r));
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            // Per un gruppo con un nome o con un numero che non c'è, Matcher lancia due eccezioni diverse.
            throw new InvalidReplacementException(e);
        }
    }
}
