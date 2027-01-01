package deer.client.analysis.monitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Le righe dei registri dei server: gravità, filtro e messaggi uguali raggruppati. */
public final class LogEntries {
    public enum Severity {
        INFO, WARNING, ERROR
    }

    /** {@code count} è quante volte il messaggio compare; {@code time} è l'ultima. */
    public record Entry(String time, Severity severity, String message, int count) {}

    private static final Pattern STAMP = Pattern.compile("^(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)\\S*\\s+(.*)$");
    private static final Pattern SQL_SEVERITY = Pattern.compile("Severity: (\\d+)");

    private LogEntries() {}

    /** Dalle righe della query: tre colonne, oppure il testo intero del file in una. */
    public static List<Entry> read(List<List<String>> rows) {
        List<Entry> out = new ArrayList<>();
        for (List<String> row : rows) {
            if (row.size() >= 3) {
                String source = text(row.get(1));
                String message = text(row.get(2)).strip();
                out.add(new Entry(text(row.get(0)), severity(source, message), message, 1));
            } else {
                for (String line : text(row.get(0)).split("\\R")) {
                    Matcher m = STAMP.matcher(line);
                    String message = m.matches() ? m.group(2) : line.strip();
                    if (!message.isBlank()) {
                        out.add(new Entry(m.matches() ? m.group(1) : "", severity("", message), message, 1));
                    }
                }
            }
        }
        return out;
    }

    static Severity severity(String source, String message) {
        String s = source.toUpperCase(Locale.ROOT);
        Matcher m = SQL_SEVERITY.matcher(message);
        if (m.find()) {
            return Integer.parseInt(m.group(1)) > 10 ? Severity.ERROR : Severity.INFO;
        }
        if (s.equals("ERROR") || message.contains("ERROR:") || message.contains("FATAL:")
                || message.contains("PANIC:") || message.startsWith("Error:")) {
            return Severity.ERROR;
        }
        return s.equals("WARNING") || message.contains("WARNING:") ? Severity.WARNING : Severity.INFO;
    }

    /** Dalla gravità in su, nel periodo (date {@code AAAA-MM-GG}, anche vuote), con il testo cercato. */
    public static List<Entry> filter(List<Entry> entries, Severity atLeast, String from, String to, String search) {
        String needle = search.strip().toLowerCase(Locale.ROOT);
        return entries.stream().filter(e -> e.severity().compareTo(atLeast) >= 0)
                .filter(e -> from.isBlank() || e.time().compareTo(from.strip()) >= 0)
                // La tilde viene dopo le cifre: il giorno finale è compreso tutto.
                .filter(e -> to.isBlank() || e.time().compareTo(to.strip() + "~") <= 0)
                .filter(e -> needle.isEmpty() || e.message().toLowerCase(Locale.ROOT).contains(needle)).toList();
    }

    /** I messaggi uguali una volta sola, con il numero e l'ultimo momento. */
    public static List<Entry> grouped(List<Entry> entries) {
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Entry e : entries) {
            out.merge(e.message(), e, (a, b) -> new Entry(a.time().compareTo(b.time()) >= 0 ? a.time() : b.time(),
                    a.severity(), a.message(), a.count() + b.count()));
        }
        return List.copyOf(out.values());
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }
}
