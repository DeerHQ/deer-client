package deer.client.engine.script;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code COLUMN}, {@code BREAK}, {@code TTITLE} e {@code BTITLE} nell'uscita in testo. */
final class ScriptLayout {
    private static final class Column {
        String heading;
        String format;
        boolean hidden;
    }

    private static final Pattern WORD = Pattern.compile("'((?:[^']|'')*)'|\"([^\"]*)\"|(\\S+)");

    private final Map<String, Column> columns = new HashMap<>();
    /** Colonne di BREAK con le righe vuote da lasciare quando il valore cambia. */
    private final Map<String, Integer> breaks = new LinkedHashMap<>();
    private List<String> top = List.of();
    private List<String> bottom = List.of();

    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            out.add(m.group(1) != null ? m.group(1).replace("''", "'") : m.group(2) != null ? m.group(2) : m.group(3));
        }
        return out;
    }

    private static String key(String name) {
        return name.toUpperCase(Locale.ROOT);
    }

    /** Applica il comando; falso se qualche opzione non si è capita. */
    boolean command(String name, String rest) {
        List<String> w = words(rest);
        return switch (name) {
            case "COLUMN" -> column(w);
            case "BREAK" -> breaks(w);
            case "TTITLE", "BTITLE" -> title(name, w);
            default -> clear(w);
        };
    }

    private boolean column(List<String> w) {
        if (w.isEmpty()) {
            return false;
        }
        Column c = columns.computeIfAbsent(key(w.getFirst()), k -> new Column());
        boolean all = true;
        for (int i = 1; i < w.size(); i++) {
            String option = key(w.get(i));
            String value = i + 1 < w.size() ? w.get(i + 1) : null;
            if ((option.equals("HEADING") || option.equals("HEA")) && value != null) {
                c.heading = value.replace('|', ' ');
                i++;
            } else if ((option.equals("FORMAT") || option.equals("FOR")) && value != null) {
                c.format = value;
                i++;
            } else if (option.equals("NOPRINT") || option.equals("NOPRI")) {
                c.hidden = true;
            } else if (option.equals("PRINT") || option.equals("PRI")) {
                c.hidden = false;
            } else if (option.equals("CLEAR") || option.equals("CLE")) {
                columns.remove(key(w.getFirst()));
            } else {
                all = false;
            }
        }
        return all;
    }

    private boolean breaks(List<String> w) {
        breaks.clear();
        String last = null;
        boolean all = true;
        for (int i = 0; i < w.size(); i++) {
            String option = key(w.get(i));
            if (option.equals("ON") && i + 1 < w.size()) {
                last = key(w.get(++i));
                breaks.put(last, 0);
            } else if ((option.equals("SKIP") || option.equals("SKI")) && last != null && i + 1 < w.size()
                    && w.get(i + 1).matches("\\d{1,2}")) {
                breaks.put(last, Integer.parseInt(w.get(++i)));
            } else if (!option.equals("NODUPLICATES") && !option.equals("NODUP")) {
                all = false;
            }
        }
        return all;
    }

    private boolean title(String name, List<String> w) {
        List<String> lines;
        boolean all = true;
        if (w.isEmpty() || key(w.getFirst()).equals("OFF")) {
            lines = List.of();
        } else {
            List<String> text = new ArrayList<>();
            for (String part : w) {
                String k = key(part);
                if (k.matches("LEFT|CENTER|CENTRE|RIGHT|ON")) {
                    continue;
                }
                if (k.matches("SKIP|COL|TAB|BOLD|FORMAT")) {
                    all = false;
                    continue;
                }
                text.add(part);
            }
            lines = List.of(String.join(" ", text).split("\\|"));
        }
        if (name.equals("TTITLE")) {
            top = lines;
        } else {
            bottom = lines;
        }
        return all;
    }

    private boolean clear(List<String> w) {
        String what = w.isEmpty() ? "" : key(w.getFirst());
        if (what.startsWith("COL")) {
            columns.clear();
        } else if (what.startsWith("BRE")) {
            breaks.clear();
        } else {
            return false;
        }
        return true;
    }

    /** Le righe di un risultato come testo separato da tabulazioni; una per ogni risultato. */
    final class Printer {
        private final List<String> names;
        private List<Object> previous;

        Printer(List<String> names) {
            this.names = names;
        }

        List<String> header() {
            List<String> out = new ArrayList<>(top);
            List<String> cells = new ArrayList<>();
            for (String name : names) {
                Column c = columns.get(key(name));
                if (c == null || !c.hidden) {
                    cells.add(c == null ? name : pad(c.heading == null ? name : c.heading, c.format));
                }
            }
            out.add(String.join("\t", cells));
            return out;
        }

        List<String> row(List<?> values) {
            List<String> out = new ArrayList<>();
            List<String> cells = new ArrayList<>();
            boolean changed = false;
            int skip = 0;
            for (int i = 0; i < names.size(); i++) {
                Integer breakSkip = breaks.get(key(names.get(i)));
                Object value = values.get(i);
                boolean repeated = false;
                if (breakSkip != null) {
                    boolean differs = previous != null && !Objects.equals(previous.get(i), value);
                    if (differs) {
                        skip = Math.max(skip, breakSkip);
                    }
                    // Se cambia una colonna a sinistra, quelle a destra si riscrivono.
                    changed |= differs;
                    repeated = previous != null && !changed;
                }
                Column c = columns.get(key(names.get(i)));
                if (c == null || !c.hidden) {
                    cells.add(repeated ? "" : format(value, c == null ? null : c.format));
                }
            }
            for (int i = 0; i < skip; i++) {
                out.add("");
            }
            previous = new ArrayList<>(values);
            out.add(String.join("\t", cells));
            return out;
        }

        List<String> footer() {
            return bottom;
        }
    }

    private static String pad(String text, String format) {
        if (format == null || !format.matches("(?i)a\\d{1,4}")) {
            return text;
        }
        // Si allinea senza troncare: nessun dato si perde.
        return text + " ".repeat(Math.max(0, Integer.parseInt(format.substring(1)) - text.length()));
    }

    static String format(Object value, String format) {
        if (value == null) {
            return "";
        }
        if (format != null && format.matches("[$]?[90,]*[90](\\.[90]+)?") && value instanceof Number) {
            DecimalFormat f = new DecimalFormat((format.startsWith("$") ? "$" : "")
                    + format.replace("$", "").replace('9', '#'), DecimalFormatSymbols.getInstance(Locale.ROOT));
            return f.format(new BigDecimal(value.toString()));
        }
        return pad(value.toString(), format);
    }
}
