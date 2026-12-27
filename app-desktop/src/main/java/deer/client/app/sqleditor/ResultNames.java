package deer.client.app.sqleditor;

import deer.client.sql.SqlStatement;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il nome che uno script dà al risultato di una query: un commento
 * {@code -- @name Clienti attivi} nelle righe di commento attaccate sopra
 * l'istruzione. Una riga vuota in mezzo lo stacca: così il nome di una query
 * commentata per intero non passa a quella dopo. Se ce n'è più d'uno vale il
 * più vicino.
 *
 * <p>Resta un commento e non un comando come {@code @set}, perché lo script
 * si possa eseguire anche in un altro client.
 */
public final class ResultNames {
    private static final Pattern NAME = Pattern.compile("--\\s*@name\\s+(\\S.*)", Pattern.CASE_INSENSITIVE);

    private ResultNames() {}

    /**
     * Dà a ogni istruzione il nome scritto sopra di lei nello script.
     *
     * @param statements le istruzioni, con le posizioni in {@code script}
     * @param script il testo da cui vengono
     * @return le istruzioni nello stesso ordine; quelle senza un nome sono le stesse di prima
     */
    public static List<SqlStatement> attach(List<SqlStatement> statements, String script) {
        return statements.stream().map(s -> {
            String name = above(script, s.start());
            return name == null ? s : s.withResultName(name);
        }).toList();
    }

    /** Il nome nelle righe di commento che finiscono subito sopra {@code start}; {@code null} se non c'è. */
    static String above(String script, int start) {
        int lineStart = script.lastIndexOf('\n', start - 1) + 1;
        if (start == 0 || !script.substring(lineStart, start).isBlank()) {
            return null;
        }
        while (lineStart > 0) {
            int end = lineStart - 1;
            lineStart = end == 0 ? 0 : script.lastIndexOf('\n', end - 1) + 1;
            String line = script.substring(lineStart, end).strip();
            if (!line.startsWith("--")) {
                return null;
            }
            String name = name(line);
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    /**
     * Il nome nei commenti con cui comincia il testo di un'istruzione: capita
     * con una selezione, o dopo un comando come {@code @set}.
     *
     * @param sql il testo dell'istruzione
     * @return il nome, {@code null} se non c'è
     */
    static String leading(String sql) {
        String name = null;
        int from = 0;
        while (from < sql.length()) {
            int nl = sql.indexOf('\n', from);
            String line = sql.substring(from, nl < 0 ? sql.length() : nl).strip();
            if (line.isEmpty()) {
                name = null;
            } else if (!line.startsWith("--")) {
                return name;
            } else {
                String found = name(line);
                name = found == null ? name : found;
            }
            from = nl < 0 ? sql.length() : nl + 1;
        }
        return null;
    }

    private static String name(String line) {
        Matcher m = NAME.matcher(line);
        return m.matches() ? m.group(1) : null;
    }
}
