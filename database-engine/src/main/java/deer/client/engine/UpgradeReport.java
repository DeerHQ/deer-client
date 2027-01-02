package deer.client.engine;

import deer.client.db.admin.UpgradeCheck;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Il rapporto di aggiornamento: si esegue regola per regola, si salva e si confronta col precedente. */
public final class UpgradeReport {
    public static final List<String> COLUMNS = List.of("SEVERITY", "OWNER", "NAME", "TYPE", "LINE", "FEATURE",
            "REPLACEMENT", "SOURCE");

    private UpgradeReport() {}

    /** Una segnalazione, nell'ordine di {@link #COLUMNS}; solo nomi di oggetti, mai dati delle tabelle. */
    public static List<List<String>> run(Connection connection, List<UpgradeCheck> checks) {
        List<List<String>> out = new ArrayList<>();
        for (UpgradeCheck check : checks) {
            try (var statement = connection.createStatement(); var rs = statement.executeQuery(check.sql())) {
                while (rs.next()) {
                    List<String> row = new ArrayList<>();
                    for (int i = 1; i <= COLUMNS.size(); i++) {
                        row.add(rs.getString(i) == null ? "" : rs.getString(i));
                    }
                    out.add(row);
                }
            } catch (SQLException e) {
                // Permesso mancante o vista assente: lo si dice, non lo si salta.
                out.add(List.of("NOT_CHECKED", "", "", "", "", check.feature(),
                        String.valueOf(e.getMessage()).strip().replaceAll("\\s+", " "), ""));
            }
        }
        return out;
    }

    public static boolean blocked(List<List<String>> rows) {
        return rows.stream().anyMatch(r -> r.getFirst().equals("BLOCK"));
    }

    public static String write(List<List<String>> rows) {
        StringBuilder out = new StringBuilder(String.join("\t", COLUMNS)).append('\n');
        rows.forEach(r -> out.append(String.join("\t", r.stream().map(v -> v.replaceAll("[\t\r\n]", " ")).toList()))
                .append('\n'));
        return out.toString();
    }

    public static List<List<String>> read(String text) {
        return text.lines().skip(1).map(l -> List.of(l.split("\t", -1)))
                .filter(r -> r.size() == COLUMNS.size()).toList();
    }

    /** Che cosa è risolto, nuovo o rimasto: la riga del codice non conta, perché si sposta. */
    public static Comparison compare(List<List<String>> before, List<List<String>> after) {
        Map<String, Integer> old = new HashMap<>();
        before.forEach(r -> old.merge(key(r), 1, Integer::sum));
        List<List<String>> added = new ArrayList<>();
        List<List<String>> remaining = new ArrayList<>();
        for (List<String> row : after) {
            Integer left = old.get(key(row));
            if (left != null && left > 0) {
                old.put(key(row), left - 1);
                remaining.add(row);
            } else {
                added.add(row);
            }
        }
        List<List<String>> resolved = new ArrayList<>();
        for (List<String> row : before) {
            if (old.getOrDefault(key(row), 0) > 0) {
                old.merge(key(row), -1, Integer::sum);
                resolved.add(row);
            }
        }
        return new Comparison(resolved, added, remaining);
    }

    private static String key(List<String> r) {
        return String.join("\u0000", r.get(1), r.get(2), r.get(3), r.get(5));
    }

    public record Comparison(List<List<String>> resolved, List<List<String>> added, List<List<String>> remaining) {}
}
