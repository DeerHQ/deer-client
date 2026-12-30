package deer.client.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Legge le risposte del modello: la query generata e il testo di una spiegazione. */
public final class ReplyParser {
    private static final Pattern FENCE = Pattern.compile("```([A-Za-z0-9_+-]*)[ \\t]*\\R(.*?)```", Pattern.DOTALL);

    private ReplyParser() {}

    /**
     * La query di una risposta: il primo blocco {@code ```sql}, altrimenti il
     * primo blocco di codice, altrimenti tutto il testo.
     *
     * @return la query senza spazi ai lati; vuota se la risposta è vuota
     */
    public static String extractSql(String reply) {
        if (reply == null) {
            return "";
        }
        Matcher m = FENCE.matcher(reply);
        String first = null;
        while (m.find()) {
            String lang = m.group(1).toLowerCase(Locale.ROOT);
            if (lang.equals("sql") || lang.endsWith("sql")) {
                return m.group(2).strip();
            }
            if (first == null) {
                first = m.group(2).strip();
            }
        }
        if (first != null) {
            return first;
        }
        String text = reply.strip();
        // Un blocco aperto e mai chiuso, per una risposta troncata.
        if (text.startsWith("```")) {
            int nl = text.indexOf('\n');
            text = nl < 0 ? "" : text.substring(nl + 1).strip();
        }
        return text;
    }

    /**
     * Le modifiche proposte in una risposta: ogni blocco di SQL, con il
     * paragrafo che lo precede come motivo. Senza blocchi non ce ne sono: il
     * testo è solo una spiegazione.
     */
    public static List<Proposal> proposals(String reply) {
        List<Proposal> out = new ArrayList<>();
        if (reply == null) {
            return out;
        }
        Matcher m = FENCE.matcher(reply);
        int from = 0;
        while (m.find()) {
            String lang = m.group(1).toLowerCase(Locale.ROOT);
            String[] before = reply.substring(from, m.start()).strip().split("\\R\\s*\\R");
            from = m.end();
            if ((lang.isEmpty() || lang.endsWith("sql")) && !m.group(2).isBlank()) {
                out.add(new Proposal(before[before.length - 1], m.group(2)));
            }
        }
        return out;
    }

    /** Il testo di una spiegazione, senza spazi ai lati. */
    public static String explanation(String reply) {
        return reply == null ? "" : reply.strip();
    }
}
