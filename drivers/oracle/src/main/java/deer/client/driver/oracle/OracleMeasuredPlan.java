package deer.client.driver.oracle;

import deer.client.core.Explanation;
import deer.client.db.plan.PlanNode;
import deer.client.db.plan.PlanReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Il piano misurato: l'istruzione gira con il suggerimento {@code gather_plan_statistics}, che non
 * cambia la sessione, e le misure si leggono da {@code V$SQL_PLAN_STATISTICS_ALL}.
 */
final class OracleMeasuredPlan implements PlanReader {
    private static final Set<String> MEASURABLE = Set.of("select", "with", "insert", "update", "delete", "merge");

    /** Fallisce prima di eseguire se mancano i permessi sulle viste. */
    static final String CHECK = "SELECT 1 FROM v$sql_plan_statistics_all s, v$session v WHERE 1 = 0";

    static final String QUERY = "SELECT p.id dc_id, p.parent_id dc_parent, p.operation dc_operation, "
            + "p.options dc_options, p.object_owner dc_owner, p.object_name dc_object, p.cost dc_cost, "
            + "p.cardinality dc_estimated, p.last_output_rows dc_actual, p.last_starts dc_starts, "
            + "p.last_elapsed_time dc_micros, p.last_cr_buffer_gets + p.last_cu_buffer_gets dc_logical, "
            + "p.last_disk_reads dc_physical, p.last_memory_used dc_memory, "
            + "p.access_predicates dc_access, p.filter_predicates dc_filter "
            + "FROM v$sql_plan_statistics_all p WHERE (p.sql_id, p.child_number) = "
            + "(SELECT prev_sql_id, prev_child_number FROM v$session "
            + "WHERE sid = SYS_CONTEXT('USERENV', 'SID')) ORDER BY p.id";

    /** L'istruzione con il suggerimento dopo il primo verbo; vuoto se non si può misurare. */
    static Optional<String> hinted(String sql) {
        boolean first = true;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (sql.startsWith("--", i)) {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? sql.length() : end;
            } else if (sql.startsWith("/*", i)) {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? sql.length() : end + 1;
            } else if (c == '\'' || c == '"') {
                int end = sql.indexOf(c, i + 1);
                i = end < 0 ? sql.length() : end;
            } else if (Character.isLetter(c)) {
                int end = i;
                while (end < sql.length() && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '_')) {
                    end++;
                }
                String word = sql.substring(i, end).toLowerCase(Locale.ROOT);
                if (first && !MEASURABLE.contains(word)) {
                    return Optional.empty();
                }
                first = false;
                if (MEASURABLE.contains(word) && !word.equals("with")) {
                    return Optional.of(insert(sql, end));
                }
                i = end - 1;
            }
        }
        return Optional.empty();
    }

    private static String insert(String sql, int at) {
        int next = at;
        while (next < sql.length() && Character.isWhitespace(sql.charAt(next))) {
            next++;
        }
        // Oracle legge un solo commento di suggerimenti: se c'è già, si aggiunge lì dentro.
        return sql.startsWith("/*+", next)
                ? sql.substring(0, next + 3) + " gather_plan_statistics" + sql.substring(next + 3)
                : sql.substring(0, at) + " /*+ gather_plan_statistics */" + sql.substring(at);
    }

    @Override
    public Optional<List<PlanNode>> read(List<String> labels, List<List<Object>> rows) {
        Map<String, Integer> column = new HashMap<>();
        for (int i = 0; i < labels.size(); i++) {
            column.put(labels.get(i).toLowerCase(Locale.ROOT), i);
        }
        if (!column.containsKey("dc_id") || rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, List<List<Object>>> children = new HashMap<>();
        for (List<Object> row : rows) {
            children.computeIfAbsent(text(row, column, "dc_parent"), k -> new ArrayList<>()).add(row);
        }
        return Optional.of(children.getOrDefault("", List.of()).stream()
                .map(r -> node(r, column, children)).toList());
    }

    private static PlanNode node(List<Object> row, Map<String, Integer> column,
            Map<String, List<List<Object>>> children) {
        Map<String, String> properties = new LinkedHashMap<>();
        String access = text(row, column, "dc_access");
        String filter = text(row, column, "dc_filter");
        if (!access.isEmpty()) {
            properties.put("access", access);
        }
        if (!filter.isEmpty()) {
            properties.put("filter", filter);
        }
        String owner = text(row, column, "dc_owner");
        String object = text(row, column, "dc_object");
        Double micros = number(row, column, "dc_micros");
        String id = text(row, column, "dc_id");
        return new PlanNode((text(row, column, "dc_operation") + " " + text(row, column, "dc_options")).strip(),
                owner.isEmpty() || object.isEmpty() ? object : owner + "." + object,
                new PlanNode.Metrics(number(row, column, "dc_cost"), number(row, column, "dc_estimated"),
                        number(row, column, "dc_actual"), number(row, column, "dc_starts"),
                        micros == null ? null : micros / 1000, null, number(row, column, "dc_logical"),
                        number(row, column, "dc_physical"), number(row, column, "dc_memory")),
                properties, List.of(),
                children.getOrDefault(id, List.of()).stream().map(r -> node(r, column, children)).toList());
    }

    private static String text(List<Object> row, Map<String, Integer> column, String name) {
        Integer i = column.get(name);
        return i == null || row.get(i) == null ? "" : row.get(i).toString();
    }

    private static Double number(List<Object> row, Map<String, Integer> column, String name) {
        String value = text(row, column, name);
        try {
            return value.isEmpty() ? null : Double.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public Optional<Explanation> failure(String message) {
        return message.contains("ORA-00942") || message.contains("ORA-01031")
                ? Optional.of(Explanation.of(OracleProblem.NO_MEASURE_GRANT))
                : Optional.empty();
    }
}
