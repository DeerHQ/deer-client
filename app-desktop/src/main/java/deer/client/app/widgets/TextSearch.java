package deer.client.app.widgets;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Ricerca e sostituzione nel testo, senza interfaccia: trova tutte le
 * corrispondenze, sceglie la successiva o la precedente rispetto a una
 * posizione, sostituisce una corrispondenza o tutte. Le corrispondenze vuote
 * (per esempio quelle di {@code ^} o {@code a*} in modalità regex) si
 * ignorano: non c'è niente da evidenziare né da sostituire.
 */
public final class TextSearch {
    /** Numero massimo di corrispondenze raccolte: oltre, la ricerca si ferma. */
    public static final int MAX_MATCHES = 100_000;

    private TextSearch() {}

    /**
     * Opzioni di ricerca.
     *
     * @param matchCase distingue maiuscole e minuscole
     * @param wholeWord solo parole intere (lettere, cifre e {@code _} non attaccate)
     * @param regex il testo cercato è un'espressione regolare Java
     */
    public record Options(boolean matchCase, boolean wholeWord, boolean regex) {
        /** Nessuna opzione: testo letterale, maiuscole e minuscole indifferenti. */
        public static final Options DEFAULT = new Options(false, false, false);
    }

    /**
     * Una corrispondenza: l'intervallo {@code [start, end)} nel testo.
     *
     * @param start inizio, incluso
     * @param end fine, esclusa
     */
    public record Match(int start, int end) {
        /** Lunghezza della corrispondenza. */
        public int length() {
            return end - start;
        }
    }

    /**
     * Esito di una sostituzione di tutte le corrispondenze.
     *
     * @param text il testo dopo la sostituzione
     * @param count quante corrispondenze sono state sostituite
     * @param start dove comincia la prima corrispondenza sostituita, nel testo di prima
     * @param end dove finisce l'ultima corrispondenza sostituita, nel testo di prima
     */
    public record ReplaceResult(String text, int count, int start, int end) {}

    /**
     * Compila la ricerca in un'espressione regolare.
     *
     * @throws PatternSyntaxException se la regex non è valida
     */
    public static Pattern compile(String query, Options options) {
        String body = options.regex() ? query : Pattern.quote(query);
        if (options.wholeWord()) {
            body = "(?<![\\p{L}\\p{N}_])(?:" + body + ")(?![\\p{L}\\p{N}_])";
        }
        int flags = Pattern.MULTILINE;
        if (!options.matchCase()) {
            flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        }
        return Pattern.compile(body, flags);
    }

    /**
     * Trova tutte le corrispondenze non vuote, in ordine. Una ricerca vuota
     * non trova niente.
     *
     * @throws PatternSyntaxException se la regex non è valida
     */
    public static List<Match> findAll(CharSequence text, String query, Options options) {
        List<Match> out = new ArrayList<>();
        if (query == null || query.isEmpty() || text == null) {
            return out;
        }
        Matcher m = compile(query, options).matcher(text);
        while (m.find() && out.size() < MAX_MATCHES) {
            if (m.end() > m.start()) {
                out.add(new Match(m.start(), m.end()));
            }
        }
        return out;
    }

    /**
     * Indice della prima corrispondenza che comincia in {@code position} o
     * dopo; se non ce n'è, si ricomincia dalla prima. -1 se la lista è vuota.
     */
    public static int indexAtOrAfter(List<Match> matches, int position) {
        if (matches.isEmpty()) {
            return -1;
        }
        int lo = 0;
        int hi = matches.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (matches.get(mid).start() < position) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo == matches.size() ? 0 : lo;
    }

    /**
     * Indice dell'ultima corrispondenza che comincia prima di
     * {@code position}; se non ce n'è, si riparte dall'ultima. -1 se la lista
     * è vuota.
     */
    public static int indexBefore(List<Match> matches, int position) {
        if (matches.isEmpty()) {
            return -1;
        }
        int lo = 0;
        int hi = matches.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (matches.get(mid).start() < position) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo == 0 ? matches.size() - 1 : lo - 1;
    }

    /**
     * Il testo che prende il posto della corrispondenza {@code match}. In
     * modalità regex {@code $1} e {@code \} funzionano come in
     * {@link Matcher#replaceAll(String)}; altrimenti la sostituzione è
     * letterale.
     *
     * @throws IllegalArgumentException se la corrispondenza non è più valida,
     *     o la sostituzione regex è malformata o nomina un gruppo che non c'è
     */
    public static String replacementFor(CharSequence text, Match match, String query, String replacement,
            Options options) {
        if (!options.regex()) {
            return replacement;
        }
        Matcher m = compile(query, options).matcher(text);
        if (!m.find(match.start()) || m.start() != match.start() || m.end() != match.end()) {
            throw new IllegalArgumentException("La corrispondenza non è più nel testo");
        }
        StringBuilder sb = new StringBuilder();
        appendReplacement(m, sb, replacement);
        return sb.substring(match.start());
    }

    /**
     * Sostituisce tutte le corrispondenze non vuote, anche oltre
     * {@link #MAX_MATCHES}: quel limite vale solo per l'elenco di
     * {@link #findAll}, e il tratto cambiato si legge dal risultato.
     *
     * @throws PatternSyntaxException se la regex non è valida
     * @throws IllegalArgumentException se la sostituzione regex è malformata
     *     o nomina un gruppo che non c'è
     */
    public static ReplaceResult replaceAll(String text, String query, String replacement, Options options) {
        if (query == null || query.isEmpty()) {
            return new ReplaceResult(text, 0, 0, 0);
        }
        String repl = options.regex() ? replacement : Matcher.quoteReplacement(replacement);
        Matcher m = compile(query, options).matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int count = 0;
        int start = 0;
        int end = 0;
        while (m.find()) {
            if (m.end() > m.start()) {
                if (count == 0) {
                    start = m.start();
                }
                end = m.end();
                appendReplacement(m, sb, repl);
                count++;
            }
        }
        m.appendTail(sb);
        return new ReplaceResult(sb.toString(), count, start, end);
    }

    /** Come {@link Matcher#appendReplacement}, che però per un gruppo inesistente lancia un'eccezione di indice. */
    private static void appendReplacement(Matcher m, StringBuilder out, String replacement) {
        try {
            m.appendReplacement(out, replacement);
        } catch (IndexOutOfBoundsException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
}
