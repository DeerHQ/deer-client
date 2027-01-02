package deer.client.app.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le voci di un file di rete ({@code nome = valore}, anche su più righe fra parentesi), con la loro posizione: si
 * cambia una voce alla volta e il resto del testo, commenti compresi, resta com'è.
 */
final class NetworkEntries {
    private static final Pattern HEAD = Pattern.compile("(?m)^([A-Za-z0-9_][A-Za-z0-9_.,\\- ]*?)[ \\t]*=");

    /** Una voce: il nome e l'intervallo {@code [start, end)} del testo. */
    record Entry(String name, int start, int end) {
        @Override
        public String toString() {
            return name;
        }
    }

    private NetworkEntries() {}

    static List<Entry> of(String text) {
        List<Entry> out = new ArrayList<>();
        Matcher m = HEAD.matcher(text);
        int from = 0;
        while (m.find(from)) {
            int end = end(text, m.end());
            out.add(new Entry(m.group(1), m.start(), end));
            from = Math.max(end, m.end());
        }
        return out;
    }

    /** Dalla «=»: fino alla parentesi che chiude il valore, o alla fine della riga se non ne ha. */
    private static int end(String text, int at) {
        int depth = 0;
        boolean opened = false;
        int last = at;
        for (int i = at; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '#') {
                while (i + 1 < text.length() && text.charAt(i + 1) != '\n') {
                    i++;
                }
                continue;
            }
            if (c == '(') {
                depth++;
                opened = true;
            } else if (c == ')') {
                depth--;
            }
            if (!Character.isWhitespace(c)) {
                last = i + 1;
            }
            if (c == '\n' && depth <= 0) {
                // Un valore può cominciare alla riga dopo, se rientrata.
                boolean continues = i + 1 < text.length() && (text.charAt(i + 1) == ' ' || text.charAt(i + 1) == '\t'
                        || text.charAt(i + 1) == '(');
                if (!continues && (opened || last > at)) {
                    break;
                }
            }
        }
        return last;
    }

    /** I file inclusi con {@code IFILE}. */
    static List<String> includes(String text) {
        return of(text).stream().filter(e -> e.name().equalsIgnoreCase("IFILE"))
                .map(e -> text.substring(text.indexOf('=', e.start()) + 1, e.end()).strip()).toList();
    }

    private static Pattern parameter(String key) {
        return Pattern.compile("(?i)(\\(\\s*" + key + "\\s*=\\s*)([^()]*?)(\\s*\\))");
    }

    /** Il primo valore di un parametro fra parentesi, come HOST o PORT. */
    static Optional<String> value(String block, String key) {
        Matcher m = parameter(key).matcher(block);
        return m.find() ? Optional.of(m.group(2)) : Optional.empty();
    }

    static String with(String block, String key, String value) {
        Matcher m = parameter(key).matcher(block);
        return m.find() ? block.substring(0, m.start(2)) + value + block.substring(m.end(2)) : block;
    }
}
