package deer.client.driver.sqlserver;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ServerQueryHistory;
import java.io.StringReader;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/** La storia delle query di Query Store (SQL Server 2016 e successivi, Azure SQL). */
final class SqlServerQueryHistory implements ServerQueryHistory {
    private static final String EPOCH = "'1970-01-01T00:00:00+00:00'";

    @Override
    public String statusSql() {
        return "SELECT o.actual_state_desc, o.desired_state_desc, o.readonly_reason, o.current_storage_size_mb, "
                + "o.max_storage_size_mb, o.query_capture_mode_desc, o.flush_interval_seconds, "
                + "o.interval_length_minutes, o.stale_query_threshold_days, "
                + "(SELECT DATEDIFF_BIG(second, " + EPOCH + ", MIN(start_time)) FROM sys.query_store_runtime_stats_interval), "
                + "(SELECT DATEDIFF_BIG(second, " + EPOCH + ", MAX(end_time)) FROM sys.query_store_runtime_stats_interval), "
                + "CASE WHEN CAST(SERVERPROPERTY('EngineEdition') AS int) IN (5, 8) THEN 99 "
                + "ELSE CAST(SERVERPROPERTY('ProductMajorVersion') AS int) END "
                + "FROM sys.database_query_store_options o";
    }

    @Override
    public Status status(List<String> row) {
        return new Status(state(row.get(0)), state(row.get(1)), (int) number(row.get(2)), number(row.get(3)),
                number(row.get(4)), row.get(5), (int) number(row.get(6)), (int) number(row.get(7)),
                (int) number(row.get(8)), instant(row.get(9)), instant(row.get(10)), (int) number(row.get(11)));
    }

    private static State state(String text) {
        return switch (text == null ? "" : text) {
            case "READ_WRITE" -> State.READ_WRITE;
            case "READ_ONLY", "READ_CAPTURE_SECONDARY" -> State.READ_ONLY;
            case "OFF" -> State.OFF;
            default -> State.ERROR;
        };
    }

    private static long number(String text) {
        return text == null || text.isBlank() ? 0 : Long.parseLong(text.strip());
    }

    private static Instant instant(String seconds) {
        return seconds == null ? null : Instant.ofEpochSecond(number(seconds));
    }

    @Override
    public Set<Metric> metrics(Status status) {
        // Dal 2016, la prima versione con Query Store, ci sono tutte.
        return status.version() >= 13 ? EnumSet.allOf(Metric.class) : EnumSet.noneOf(Metric.class);
    }

    @Override
    public boolean waits(Status status) {
        return status.version() >= 14;
    }

    @Override
    public boolean customCapture(Status status) {
        return status.version() >= 15;
    }

    private static String column(Metric metric) {
        return switch (metric) {
            case DURATION -> "duration";
            case CPU -> "cpu_time";
            case LOGICAL_READS -> "logical_io_reads";
            case LOGICAL_WRITES -> "logical_io_writes";
            case MEMORY -> "query_max_used_memory";
            case EXECUTIONS -> "";
        };
    }

    /** Dai microsecondi ai millisecondi, e dalle pagine di memoria ai KB. */
    private static String scale(Metric metric) {
        return switch (metric) {
            case DURATION, CPU -> " / 1000.0";
            case MEMORY -> " * 8.0";
            default -> "";
        };
    }

    private static String aggregate(Metric metric, Stat stat) {
        if (metric == Metric.EXECUTIONS) {
            return "SUM(rs.count_executions)";
        }
        String total = "SUM(rs.avg_" + column(metric) + " * rs.count_executions)";
        String value = switch (stat) {
            case TOTAL -> total;
            case AVERAGE -> total + " / NULLIF(SUM(rs.count_executions), 0)";
            case MAXIMUM -> "MAX(rs.max_" + column(metric) + ")";
        };
        return "CAST(" + value + scale(metric) + " AS decimal(38, 2))";
    }

    private static String time(Instant t) {
        return "CAST('" + t.truncatedTo(ChronoUnit.SECONDS) + "' AS datetimeoffset)";
    }

    private static String within(Period p) {
        return "i.end_time > " + time(p.from()) + " AND i.start_time < " + time(p.to());
    }

    private static final String RUNS = "FROM sys.query_store_runtime_stats rs "
            + "JOIN sys.query_store_runtime_stats_interval i "
            + "ON i.runtime_stats_interval_id = rs.runtime_stats_interval_id "
            + "JOIN sys.query_store_plan p ON p.plan_id = rs.plan_id ";

    private static String literal(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    private static String like(String text) {
        return literal("%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                .replace("[", "\\[") + "%") + " ESCAPE '\\'";
    }

    @Override
    public String topSql(Metric metric, Stat stat, Period period, String search, boolean onlyVariable,
            Set<Long> only, int limit) {
        String mean = "SUM(rs.avg_duration * rs.count_executions) / NULLIF(SUM(rs.count_executions), 0)";
        // Varianza di tutto il periodo dalle medie e dagli scarti di ogni intervallo.
        String deviation = "SQRT(ABS(SUM((SQUARE(rs.stdev_duration) + SQUARE(rs.avg_duration)) * rs.count_executions) "
                + "/ NULLIF(SUM(rs.count_executions), 0) - SQUARE(" + mean + ")))";
        StringBuilder where = new StringBuilder("WHERE " + within(period));
        String found = search == null ? "" : search.strip();
        if (!found.isEmpty()) {
            where.append(" AND (t.query_sql_text LIKE ").append(like(found));
            if (found.matches("\\d{1,18}")) {
                where.append(" OR q.query_id = ").append(found);
            }
            where.append(')');
        }
        if (only != null) {
            where.append(" AND q.query_id IN (").append(only.isEmpty() ? "-1"
                    : only.stream().sorted().map(String::valueOf).collect(Collectors.joining(", "))).append(')');
        }
        String having = onlyVariable ? "HAVING SUM(rs.count_executions) >= 5 AND " + deviation + " >= 0.5 * " + mean
                + " " : "";
        return "SELECT TOP (" + limit + ") r.query_id, t2.query_sql_text, r.executions, r.value, r.mean_ms, "
                + "r.deviation_ms, r.plans FROM (SELECT q.query_id, q.query_text_id, "
                + "SUM(rs.count_executions) AS executions, " + aggregate(metric, stat) + " AS value, "
                + "CAST((" + mean + ") / 1000.0 AS decimal(38, 2)) AS mean_ms, "
                + "CAST((" + deviation + ") / 1000.0 AS decimal(38, 2)) AS deviation_ms, "
                + "COUNT(DISTINCT p.plan_id) AS plans " + RUNS
                + "JOIN sys.query_store_query q ON q.query_id = p.query_id "
                + "JOIN sys.query_store_query_text t ON t.query_text_id = q.query_text_id "
                + where + " GROUP BY q.query_id, q.query_text_id " + having + ") r "
                + "JOIN sys.query_store_query_text t2 ON t2.query_text_id = r.query_text_id "
                + "ORDER BY r.value DESC, r.query_id";
    }

    @Override
    public String consumptionSql(Metric metric, Period period) {
        return "SELECT DATEDIFF_BIG(second, " + EPOCH + ", i.start_time), DATEDIFF_BIG(second, " + EPOCH
                + ", i.end_time), " + aggregate(metric, Stat.TOTAL) + " " + RUNS + "WHERE " + within(period)
                + " GROUP BY i.start_time, i.end_time ORDER BY i.start_time";
    }

    @Override
    public String trendSql(long queryId, Metric metric, Period period) {
        return "SELECT DATEDIFF_BIG(second, " + EPOCH + ", i.start_time), p.plan_id, SUM(rs.count_executions), "
                + aggregate(metric, Stat.AVERAGE) + ", " + aggregate(metric, Stat.TOTAL) + " " + RUNS
                + "WHERE p.query_id = " + queryId + " AND " + within(period)
                + " GROUP BY i.start_time, p.plan_id ORDER BY i.start_time, p.plan_id";
    }

    @Override
    public String plansSql(long queryId, Period period) {
        return "SELECT r.plan_id, r.first_use, r.last_use, r.executions, r.mean_ms, r.cpu_ms, p2.is_forced_plan, "
                + "p2.query_plan FROM (SELECT p.plan_id, "
                + "MIN(DATEDIFF_BIG(second, " + EPOCH + ", rs.first_execution_time)) AS first_use, "
                + "MAX(DATEDIFF_BIG(second, " + EPOCH + ", rs.last_execution_time)) AS last_use, "
                + "SUM(rs.count_executions) AS executions, " + aggregate(Metric.DURATION, Stat.AVERAGE)
                + " AS mean_ms, " + aggregate(Metric.CPU, Stat.AVERAGE) + " AS cpu_ms " + RUNS
                + "WHERE p.query_id = " + queryId + " AND " + within(period) + " GROUP BY p.plan_id) r "
                + "JOIN sys.query_store_plan p2 ON p2.plan_id = r.plan_id ORDER BY r.first_use, r.plan_id";
    }

    @Override
    public String readablePlan(String plan) {
        if (plan == null || plan.isBlank()) {
            return "";
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(plan)));
            StringBuilder out = new StringBuilder();
            walk(document.getDocumentElement(), 0, out);
            return out.toString();
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException
                | java.io.IOException e) {
            return plan;
        }
    }

    private static void walk(Element element, int depth, StringBuilder out) {
        int next = depth;
        if (element.getTagName().equals("RelOp")) {
            out.append("  ".repeat(depth)).append(element.getAttribute("PhysicalOp"));
            String object = object(element);
            if (!object.isEmpty()) {
                out.append(' ').append(object);
            }
            out.append('\n');
            next = depth + 1;
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element e) {
                walk(e, next, out);
            }
        }
    }

    /** La tabella o l'indice letto da un operatore, senza scendere negli operatori figli. */
    private static String object(Element element) {
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element e && !e.getTagName().equals("RelOp")) {
                if (e.getTagName().equals("Object")) {
                    return (e.getAttribute("Table") + " " + e.getAttribute("Index")).strip();
                }
                String found = object(e);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    @Override
    public String waitsSql(Period period) {
        return "SELECT DATEDIFF_BIG(second, " + EPOCH + ", i.start_time), w.wait_category_desc, "
                + "SUM(w.total_query_wait_time_ms) FROM sys.query_store_wait_stats w "
                + "JOIN sys.query_store_runtime_stats_interval i "
                + "ON i.runtime_stats_interval_id = w.runtime_stats_interval_id WHERE " + within(period)
                + " GROUP BY i.start_time, w.wait_category_desc ORDER BY i.start_time, w.wait_category_desc";
    }

    @Override
    public String waitQueriesSql(String category, Period period, int limit) {
        return "SELECT TOP (" + limit + ") r.query_id, t.query_sql_text, r.waited FROM (SELECT q.query_id, "
                + "q.query_text_id, SUM(w.total_query_wait_time_ms) AS waited FROM sys.query_store_wait_stats w "
                + "JOIN sys.query_store_runtime_stats_interval i "
                + "ON i.runtime_stats_interval_id = w.runtime_stats_interval_id "
                + "JOIN sys.query_store_plan p ON p.plan_id = w.plan_id "
                + "JOIN sys.query_store_query q ON q.query_id = p.query_id "
                + "WHERE w.wait_category_desc = " + literal(category) + " AND " + within(period)
                + " GROUP BY q.query_id, q.query_text_id) r "
                + "JOIN sys.query_store_query_text t ON t.query_text_id = r.query_text_id "
                + "ORDER BY r.waited DESC, r.query_id";
    }

    @Override
    public List<AdminStatement> configure(Settings s, Status current) {
        String prefix = "ALTER DATABASE CURRENT SET QUERY_STORE ";
        if (!s.enabled()) {
            return List.of(AdminStatement.of(prefix + "= OFF"));
        }
        if (!Set.of("ALL", "AUTO", "NONE", "CUSTOM").contains(s.captureMode())
                || s.captureMode().equals("CUSTOM") && !customCapture(current)) {
            throw new IllegalArgumentException(s.captureMode());
        }
        if (s.maxStorageMb() < 1 || s.flushSeconds() < 1 || s.retentionDays() < 0
                || !List.of(1, 5, 10, 15, 30, 60, 1440).contains(s.intervalMinutes())) {
            throw new IllegalArgumentException("Valori fuori dai limiti.");
        }
        List<String> options = new ArrayList<>(List.of(
                "OPERATION_MODE = " + (s.readWrite() ? "READ_WRITE" : "READ_ONLY"),
                "MAX_STORAGE_SIZE_MB = " + s.maxStorageMb(), "QUERY_CAPTURE_MODE = " + s.captureMode(),
                "DATA_FLUSH_INTERVAL_SECONDS = " + s.flushSeconds(),
                "INTERVAL_LENGTH_MINUTES = " + s.intervalMinutes(),
                "CLEANUP_POLICY = (STALE_QUERY_THRESHOLD_DAYS = " + s.retentionDays() + ")",
                "SIZE_BASED_CLEANUP_MODE = AUTO"));
        if (waits(current)) {
            options.add("WAIT_STATS_CAPTURE_MODE = " + (s.waits() ? "ON" : "OFF"));
        }
        if (s.captureMode().equals("CUSTOM")) {
            List<Integer> c = s.capturePolicy();
            options.add("QUERY_CAPTURE_POLICY = (EXECUTION_COUNT = " + c.get(0) + ", TOTAL_COMPILE_CPU_TIME_MS = "
                    + c.get(1) + ", TOTAL_EXECUTION_CPU_TIME_MS = " + c.get(2)
                    + ", STALE_CAPTURE_POLICY_THRESHOLD = " + c.get(3) + " HOURS)");
        }
        return List.of(AdminStatement.of(prefix + "= ON (" + String.join(", ", options) + ")"));
    }

    @Override
    public List<AdminStatement> clear() {
        return List.of(AdminStatement.of("ALTER DATABASE CURRENT SET QUERY_STORE CLEAR"));
    }
}
