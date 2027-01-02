package deer.client.db;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Un file di traccia estesa (evento 10046) riassunto per istruzione. */
public final class TraceReport {
    private static final Pattern CURSOR = Pattern.compile("PARSING IN CURSOR #(\\d+) .*?sqlid='([^']*)'.*");
    private static final Pattern CALL = Pattern.compile("(PARSE|EXEC|FETCH) #(\\d+):(.*)");
    private static final Pattern WAIT = Pattern.compile("WAIT #(\\d+): nam='(.*?)' ela= *(\\d+).*");
    private static final Pattern PLAN = Pattern.compile("STAT #(\\d+) id=(\\d+) cnt=(\\d+) pid=(\\d+) .*?op='(.*)'");

    /** I totali di un'istruzione; tempi in microsecondi. */
    public static final class Statement {
        public final String id;
        public final String text;
        public long parses;
        public long executions;
        public long fetches;
        public long cpu;
        public long elapsed;
        public long disk;
        public long buffers;
        public long rows;
        public long waited;
        /** Microsecondi per nome dell'attesa. */
        public final Map<String, Long> waits = new LinkedHashMap<>();
        private final Map<Integer, String> plan = new LinkedHashMap<>();
        private final Map<Integer, Integer> depth = new LinkedHashMap<>();

        private Statement(String id, String text) {
            this.id = id;
            this.text = text;
        }

        /** Il piano registrato, una riga per passo con le righe prodotte. */
        public String plan() {
            return String.join("\n", plan.values());
        }
    }

    private final Map<String, Statement> statements = new LinkedHashMap<>();
    private final Map<String, Statement> cursors = new LinkedHashMap<>();

    private TraceReport() {}

    public List<Statement> statements() {
        return new ArrayList<>(statements.values());
    }

    public static TraceReport of(Iterable<String> lines) {
        TraceReport out = new TraceReport();
        String cursor = null;
        String sqlId = null;
        StringBuilder text = new StringBuilder();
        for (String line : lines) {
            if (cursor != null) {
                if (line.startsWith("END OF STMT")) {
                    String id = sqlId;
                    String sql = text.toString().strip();
                    out.cursors.put(cursor, out.statements.computeIfAbsent(id.isEmpty() ? sql : id,
                            k -> new Statement(id, sql)));
                    cursor = null;
                    text.setLength(0);
                } else {
                    text.append(line).append('\n');
                }
                continue;
            }
            Matcher m = CURSOR.matcher(line);
            if (m.matches()) {
                cursor = m.group(1);
                sqlId = m.group(2);
            } else {
                out.line(line);
            }
        }
        return out;
    }

    private void line(String line) {
        Matcher m = CALL.matcher(line);
        if (m.matches()) {
            Statement s = cursors.get(m.group(2));
            if (s == null) {
                return;
            }
            switch (m.group(1)) {
                case "PARSE" -> s.parses++;
                case "EXEC" -> s.executions++;
                default -> s.fetches++;
            }
            for (String pair : m.group(3).split(",")) {
                int eq = pair.indexOf('=');
                String value = eq < 0 ? "" : pair.substring(eq + 1).strip();
                if (!value.matches("\\d{1,18}")) {
                    continue;
                }
                long n = Long.parseLong(value);
                switch (pair.substring(0, eq).strip()) {
                    case "c" -> s.cpu += n;
                    case "e" -> s.elapsed += n;
                    case "p" -> s.disk += n;
                    case "cr", "cu" -> s.buffers += n;
                    case "r" -> s.rows += n;
                    default -> { }
                }
            }
            return;
        }
        m = WAIT.matcher(line);
        if (m.matches()) {
            Statement s = cursors.get(m.group(1));
            if (s != null) {
                long n = Long.parseLong(m.group(3));
                s.waited += n;
                s.waits.merge(m.group(2), n, Long::sum);
            }
            return;
        }
        m = PLAN.matcher(line);
        if (m.matches()) {
            Statement s = cursors.get(m.group(1));
            if (s != null) {
                int id = Integer.parseInt(m.group(2));
                int level = s.depth.getOrDefault(Integer.parseInt(m.group(4)), -1) + 1;
                s.depth.put(id, level);
                s.plan.put(id, "  ".repeat(level) + m.group(5) + "  (" + m.group(3) + ")");
            }
        }
    }
}
