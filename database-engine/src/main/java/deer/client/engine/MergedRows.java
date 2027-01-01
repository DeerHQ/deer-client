package deer.client.engine;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le righe di più server in una sola griglia, con la colonna del server. Le
 * colonne sono l'unione di quelle lette; chi non ne ha una e chi non ha
 * risposto sono scritti nella griglia stessa, così restano anche nell'export.
 */
public final class MergedRows {
    /**
     * @param server il nome del server
     * @param rows ciò che ha restituito, o {@code null} se non ha risposto
     * @param error perché non ha risposto
     */
    public record Source(String server, InstanceQuery.Rows rows, String error) { }

    /** I testi della griglia: le due colonne aggiunte e le due anomalie. */
    public interface Texts {
        String serverColumn();

        String anomalyColumn();

        String noAnswer(String error);

        String missingColumns(String columns);
    }

    /**
     * @param columns server, anomalia se ce ne sono, poi i dati
     * @param rows le righe, quelle dei server senza risposta comprese
     * @param silent i server che non hanno risposto
     * @param missing per ogni server, le colonne che gli mancano
     * @param mixedTypes le colonne con tipi diversi, mostrate come testo
     */
    public record Result(List<ColumnInfo> columns, List<List<Object>> rows, List<String> silent,
            Map<String, List<String>> missing, List<String> mixedTypes) { }

    private MergedRows() {}

    public static Result merge(List<Source> sources, Texts texts) {
        // Una colonna è il nome, senza maiuscole, più quante volte si è già visto nello stesso risultato.
        Map<String, ColumnInfo> union = new LinkedHashMap<>();
        Map<String, Boolean> mixed = new HashMap<>();
        List<List<String>> keys = new ArrayList<>();
        for (Source s : sources) {
            List<String> own = new ArrayList<>();
            if (s.rows() != null) {
                Map<String, Integer> seen = new HashMap<>();
                for (ColumnInfo c : s.rows().columns()) {
                    String name = c.label().toLowerCase(java.util.Locale.ROOT);
                    String key = name + "\u0000" + seen.merge(name, 1, Integer::sum);
                    own.add(key);
                    ColumnInfo first = union.putIfAbsent(key, c);
                    if (first != null && first.jdbcType() != c.jdbcType()) {
                        mixed.put(key, true);
                    }
                }
            }
            keys.add(own);
        }
        List<String> silent = new ArrayList<>();
        Map<String, List<String>> missing = new LinkedHashMap<>();
        for (int i = 0; i < sources.size(); i++) {
            Source s = sources.get(i);
            if (s.rows() == null) {
                silent.add(s.server());
                continue;
            }
            List<String> own = keys.get(i);
            List<String> gone = union.entrySet().stream().filter(e -> !own.contains(e.getKey()))
                    .map(e -> e.getValue().label()).toList();
            if (!gone.isEmpty()) {
                missing.put(s.server(), gone);
            }
        }
        boolean anomalies = !silent.isEmpty() || !missing.isEmpty();
        List<ColumnInfo> columns = new ArrayList<>();
        columns.add(text(texts.serverColumn()));
        if (anomalies) {
            columns.add(text(texts.anomalyColumn()));
        }
        union.forEach((key, c) -> columns.add(mixed.containsKey(key) ? text(c.label()) : c));
        List<String> order = List.copyOf(union.keySet());
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            Source s = sources.get(i);
            if (s.rows() == null) {
                List<Object> row = new ArrayList<>();
                row.add(s.server());
                row.add(texts.noAnswer(s.error()));
                order.forEach(k -> row.add(null));
                rows.add(row);
                continue;
            }
            List<String> gone = missing.get(s.server());
            String anomaly = gone == null ? null : texts.missingColumns(String.join(", ", gone));
            int[] from = order.stream().mapToInt(keys.get(i)::indexOf).toArray();
            for (List<Object> read : s.rows().rows()) {
                List<Object> row = new ArrayList<>(from.length + 2);
                row.add(s.server());
                if (anomalies) {
                    row.add(anomaly);
                }
                for (int c = 0; c < from.length; c++) {
                    Object value = from[c] < 0 ? null : read.get(from[c]);
                    row.add(value != null && mixed.containsKey(order.get(c)) ? value.toString() : value);
                }
                rows.add(row);
            }
            // Un server senza righe ma con colonne mancanti deve comparire lo stesso.
            if (gone != null && s.rows().rows().isEmpty()) {
                List<Object> row = new ArrayList<>();
                row.add(s.server());
                row.add(anomaly);
                order.forEach(k -> row.add(null));
                rows.add(row);
            }
        }
        List<String> different = order.stream().filter(mixed::containsKey).map(k -> union.get(k).label()).toList();
        return new Result(columns, rows, silent, missing, different);
    }

    private static ColumnInfo text(String label) {
        return new ColumnInfo(label, "VARCHAR", Types.VARCHAR, "", 0, 0);
    }
}
