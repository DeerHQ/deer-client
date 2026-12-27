package deer.client.history;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Toglie le password dal testo di un'istruzione prima che finisca nella
 * cronologia su disco: {@code CREATE USER … PASSWORD '…'}, {@code ALTER ROLE
 * … ENCRYPTED PASSWORD '…'}, {@code CREATE LOGIN … WITH PASSWORD = '…'},
 * {@code … IDENTIFIED BY …} (Oracle, MySQL), {@code SET PASSWORD … = …}. Al
 * posto del valore resta {@code '***'}. Dopo {@code PASSWORD} si maschera
 * solo un letterale tra apici o virgolette, così {@code SELECT password FROM
 * utenti} non cambia; dopo {@code IDENTIFIED BY} anche una parola senza apici,
 * come la scrive Oracle.
 */
public final class SecretStatements {
    private static final String LITERAL = "'(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"";
    private static final Pattern AFTER_PASSWORD = Pattern.compile(
            "(?i)(\\bPASSWORD\\b(?:\\s+FOR\\s+\\S+)?\\s*(?:=\\s*)?(?:PASSWORD\\s*\\(\\s*)?)(" + LITERAL + ")");
    private static final Pattern IDENTIFIED_BY = Pattern.compile(
            "(?i)(\\bIDENTIFIED\\s+(?:WITH\\s+\\S+\\s+)?BY\\s+(?:VALUES\\s+)?)(" + LITERAL + "|[^\\s;,)]+)");

    private SecretStatements() {}

    /**
     * Il testo con le password sostituite da {@code '***'}.
     *
     * @param text l'istruzione o il messaggio, anche null
     * @return il testo mascherato, o null se era null
     */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return replace(IDENTIFIED_BY, replace(AFTER_PASSWORD, text));
    }

    private static String replace(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.replaceAll(r -> Matcher.quoteReplacement(r.group(1) + "'***'"));
    }
}
