package deer.client.engine.trace;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Toglie dalla traccia ciò che sembra un segreto: i letterali che seguono
 * una parola come {@code PASSWORD} o {@code IDENTIFIED BY} nel testo
 * dell'istruzione, i parametri di un'istruzione che nomina una colonna
 * segreta e i valori che hanno la forma di una chiave o di un token.
 */
public final class TraceMasking {
    /** Il segno che prende il posto del valore. */
    public static final String MASK = "«nascosto»";

    /** Parole che indicano un segreto, come parti di un identificatore. */
    private static final Pattern SECRET_WORD = Pattern.compile(
            "(?i)(passw(or)?d|passwd|pwd|secret|token|api_?key|access_?key|private_?key|credential|auth|salt|hash"
                    + "|identified)");

    /** Un letterale stringa che segue una parola segreta, entro qualche simbolo. */
    private static final Pattern SECRET_LITERAL = Pattern.compile(
            "(?i)((?:passw(?:or)?d|passwd|pwd|secret|token|api_?key|access_?key|private_?key|credential|identified\\s+by)"
                    + "[\\w\\s\"`\\]\\[=:(,]{0,40}?)'((?:[^']|'')*)'");

    /** Un valore che sembra una chiave: lungo, senza spazi, con lettere e cifre mescolate. */
    private static final Pattern KEY_LIKE = Pattern.compile("[A-Za-z0-9+/_.=-]{20,}");

    /** Prefissi noti di token e chiavi. */
    private static final Pattern KNOWN_PREFIX = Pattern.compile("(?i)^(sk-|ghp_|gho_|xox[abp]-|AKIA|eyJ|Bearer\\s)");

    private TraceMasking() {}

    /** Il testo dell'istruzione con i letterali segreti mascherati. */
    public static String sql(String sql) {
        return sql(sql, MASK);
    }

    /**
     * Come {@link #sql(String)} con un altro segno: nei messaggi d'errore, che si leggono in ogni
     * lingua, non va una parola italiana.
     */
    public static String sql(String sql, String mask) {
        if (sql == null || sql.isEmpty()) {
            return "";
        }
        Matcher m = SECRET_LITERAL.matcher(sql);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + "'" + mask + "'"));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Le parole dopo le quali un'istruzione porta una password o una chiave. */
    private static final Pattern CARRIES_SECRET = Pattern.compile(
            "(?i)passw(?:or)?d|passwd|passphrase|pwd|secret|token|api_?key|access_?key|private_?key|credential"
                    + "|identified|pragma\\s+(?:re)?key");

    /**
     * Vero se l'istruzione può portare una password, anche dove {@link #sql(String)} non la riconosce (senza
     * apici, o tra virgolette doppie). Chi scrive un errore non ripete né l'istruzione né il testo del
     * server: un server può riportarne il valore, o un suo pezzo, senza la parola che lo precede.
     */
    public static boolean carriesSecret(String sql) {
        return sql != null && CARRIES_SECRET.matcher(sql).find();
    }

    /** Vero se il testo nomina qualcosa di segreto: allora tutti i parametri si mascherano. */
    public static boolean mentionsSecret(String sql) {
        return sql != null && SECRET_WORD.matcher(sql).find();
    }

    /**
     * Un parametro da mostrare.
     *
     * @param secretStatement vero se l'istruzione nomina qualcosa di segreto
     * @param value il valore passato al driver
     */
    public static String parameter(boolean secretStatement, Object value) {
        if (value == null) {
            return "NULL";
        }
        if (secretStatement) {
            return MASK;
        }
        if (value instanceof byte[] bytes) {
            return "<" + bytes.length + " byte>";
        }
        if (value instanceof char[]) {
            return MASK;
        }
        String text = String.valueOf(value);
        if (looksSecret(text)) {
            return MASK;
        }
        return text.length() > 200 ? text.substring(0, 200) + "…" : text;
    }

    /** Vero se il valore ha la forma di una chiave o di un token. */
    public static boolean looksSecret(String text) {
        String t = text.strip();
        if (KNOWN_PREFIX.matcher(t).find()) {
            return true;
        }
        if (!KEY_LIKE.matcher(t).matches()) {
            return false;
        }
        boolean letters = t.chars().anyMatch(Character::isLetter);
        boolean digits = t.chars().anyMatch(Character::isDigit);
        boolean mixedCase = !t.equals(t.toLowerCase(Locale.ROOT)) && !t.equals(t.toUpperCase(Locale.ROOT));
        return letters && digits && mixedCase;
    }
}
