package deer.client.db.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * La riga e la colonna che non si convertono, dal messaggio del server o dal registro di una tabella esterna:
 * le tre forme note (file_fdw, T-SQL, registro di Oracle).
 */
public final class ReadErrors {
    /** La riga del file e la colonna, per nome o numero. */
    public record At(long row, String column) {}

    private static final Pattern COPY = Pattern.compile("line (\\d+), column ([^:\\n]+):");
    private static final Pattern BULK = Pattern.compile("row (\\d+), column (\\d+)(?: \\(([^)]+)\\))?");
    private static final Pattern LOG = Pattern.compile("error processing column (\\S+) in row (\\d+)");
    private static final int MAX = 20;

    private ReadErrors() {}

    public static List<At> find(String text) {
        List<At> out = new ArrayList<>();
        String all = text == null ? "" : text;
        Matcher m = COPY.matcher(all);
        while (m.find() && out.size() < MAX) {
            out.add(new At(Long.parseLong(m.group(1)), m.group(2).strip()));
        }
        m = BULK.matcher(all);
        while (m.find() && out.size() < MAX) {
            out.add(new At(Long.parseLong(m.group(1)), m.group(3) == null ? m.group(2) : m.group(3)));
        }
        m = LOG.matcher(all);
        while (m.find() && out.size() < MAX) {
            out.add(new At(Long.parseLong(m.group(2)), m.group(1)));
        }
        return out.stream().distinct().toList();
    }
}
