package deer.client.db.events;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Filtri, totali per gruppo ed esportazione sugli stessi eventi che si vedono in elenco. */
public final class EventReport {
    /** Per che cosa si raggruppa; {@code field} vuoto significa il nome dell'evento. */
    public enum Group {
        EVENT(""), SESSION("session_id"), DATABASE("database_name"), APPLICATION("client_app_name"),
        USER("username"), STATEMENT("statement");

        private final String field;

        Group(String field) {
            this.field = field;
        }
    }

    /** I totali di un gruppo; le durate sono in millisecondi, degli eventi che ne hanno una. */
    public record Total(String key, int count, double totalMillis, double maxMillis) {}

    private EventReport() {}

    /** Il testo dell'istruzione, qualunque sia l'evento. */
    public static String statement(CapturedEvent e) {
        for (String field : List.of("statement", "batch_text", "sql_text")) {
            if (!e.field(field).isEmpty()) {
                return e.field(field);
            }
        }
        return "";
    }

    /** Gli eventi di una sessione (vuoto: tutte) che contengono il testo dato. */
    public static List<CapturedEvent> filter(List<CapturedEvent> events, String sessionId, String text) {
        String id = sessionId == null ? "" : sessionId.strip();
        String needle = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        return events.stream().filter(e -> id.isEmpty() || e.field("session_id").equals(id))
                .filter(e -> needle.isEmpty() || e.name().toLowerCase(Locale.ROOT).contains(needle)
                        || e.fields().values().stream().anyMatch(v -> v.toLowerCase(Locale.ROOT).contains(needle)))
                .toList();
    }

    public static List<Total> totals(List<CapturedEvent> events, Group group) {
        Map<String, Total> out = new LinkedHashMap<>();
        for (CapturedEvent e : events) {
            String key = group == Group.EVENT ? e.name()
                    : group == Group.STATEMENT ? statement(e) : e.field(group.field);
            double millis = Math.max(0, e.millis());
            out.merge(key, new Total(key, 1, millis, millis), (a, b) -> new Total(key, a.count() + 1,
                    a.totalMillis() + b.totalMillis(), Math.max(a.maxMillis(), b.maxMillis())));
        }
        List<Total> list = new ArrayList<>(out.values());
        list.sort(Comparator.comparingDouble(Total::totalMillis).thenComparingInt(Total::count).reversed());
        return list;
    }

    /** CSV con intestazione; un valore che un foglio di calcolo leggerebbe come formula prende un apice. */
    public static String csv(List<String> header, List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        line(out, header);
        rows.forEach(r -> line(out, r));
        return out.toString();
    }

    private static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            String v = cells.get(i);
            if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) {
                v = "'" + v;
            }
            out.append(i > 0 ? "," : "").append('"').append(v.replace("\"", "\"\"")).append('"');
        }
        out.append("\r\n");
    }
}
