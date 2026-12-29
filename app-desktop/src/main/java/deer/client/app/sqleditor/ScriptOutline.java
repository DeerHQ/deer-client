package deer.client.app.sqleditor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * La struttura di uno script: un elemento per istruzione o comando del
 * client, con il tipo (la prima parola) e la prima riga.
 */
public final class ScriptOutline {
    /** Lunghezza massima del testo mostrato per un elemento. */
    public static final int MAX_LABEL = 80;

    /**
     * Un elemento della struttura.
     *
     * @param kind il tipo, per esempio {@code SELECT}, {@code CREATE TABLE} o {@code @SET}
     * @param label la prima riga dell'istruzione, accorciata
     * @param start inizio nel testo
     * @param end fine nel testo
     * @param line la riga dell'inizio, da 0
     */
    public record Entry(String kind, String label, int start, int end, int line) {}

    private ScriptOutline() {}

    /**
     * Gli elementi dello script.
     *
     * @param text il testo dell'editor
     * @param flavor il dialetto
     * @return gli elementi, nell'ordine del testo
     */
    public static List<Entry> of(String text, SqlFlavor flavor) {
        return of(text, new SqlScriptSplitter(flavor).split(text), flavor);
    }

    /**
     * Gli elementi dello script, con le istruzioni già divise.
     *
     * @param text il testo dell'editor
     * @param statements le sue istruzioni, come le dà lo splitter
     * @param flavor il dialetto
     * @return gli elementi, nell'ordine del testo
     */
    public static List<Entry> of(String text, List<SqlStatement> statements, SqlFlavor flavor) {
        List<Entry> out = new ArrayList<>();
        int line = 0;
        int counted = 0;
        for (ScriptVariables.Item item : ScriptVariables.items(statements, flavor)) {
            String body = switch (item) {
                case ScriptVariables.Command c -> c.text();
                case ScriptVariables.Sql s -> s.statement().text();
            };
            int leading = item instanceof ScriptVariables.Sql ? ScriptVariables.codeStart(body, 0, flavor) : 0;
            int start = item.start() + leading;
            for (int i = counted; i < start; i++) {
                if (text.charAt(i) == '\n') {
                    line++;
                }
            }
            counted = start;
            String code = body.substring(leading);
            out.add(new Entry(kind(code), label(code), start, item.end(), line));
        }
        return out;
    }

    /** La prima parola in maiuscolo, con la seconda per CREATE, DROP e ALTER. */
    static String kind(String body) {
        String[] words = withoutComments(body).strip().split("[\\s(]+", 4);
        if (words.length == 0 || words[0].isEmpty()) {
            return "";
        }
        String first = words[0].toUpperCase(Locale.ROOT);
        if (words.length > 1 && (first.equals("CREATE") || first.equals("DROP") || first.equals("ALTER"))) {
            String second = words[1].toUpperCase(Locale.ROOT);
            if (second.equals("OR") && words.length > 3) {
                // CREATE OR REPLACE VIEW: il tipo è la quarta parola.
                String[] more = withoutComments(body).strip().split("[\\s(]+", 6);
                return first + " " + (more.length > 3 ? more[3].toUpperCase(Locale.ROOT) : second);
            }
            return first + " " + second;
        }
        return first;
    }

    /** La prima riga non vuota e non di commento, accorciata. */
    static String label(String body) {
        for (String l : withoutComments(body).split("\\R")) {
            String s = l.strip();
            if (!s.isEmpty()) {
                return s.length() > MAX_LABEL ? s.substring(0, MAX_LABEL - 1) + "…" : s;
            }
        }
        return "";
    }

    private static String withoutComments(String body) {
        StringBuilder sb = new StringBuilder();
        for (String l : body.split("\\R", -1)) {
            if (!l.stripLeading().startsWith("--")) {
                sb.append(l).append('\n');
            }
        }
        return sb.toString();
    }
}
