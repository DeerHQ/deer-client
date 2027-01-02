package deer.client.engine.load;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Il risultato di una riesecuzione, per istruzione. Le istruzioni sono senza valori: ogni letterale è
 * sostituito da {@code ?}, quindi il file non li contiene.
 *
 * @param total le istruzioni registrate
 * @param executed quelle rieseguite
 * @param incomplete quelle senza valori o incomplete
 * @param writesSkipped le scritture non mandate
 * @param statements le misure di ogni istruzione
 * @param plans la forma del piano stimato delle letture, dove si è potuto leggere
 */
public record ReplayReport(long total, long executed, long incomplete, long writesSkipped,
        Map<String, Figures> statements, Map<String, String> plans) {
    public ReplayReport(long total, long executed, long incomplete, long writesSkipped,
            Map<String, Figures> statements) {
        this(total, executed, incomplete, writesSkipped, statements, Map.of());
    }

    /** Esecuzioni, tempo totale, righe totali ed errori. */
    public record Figures(long count, double millis, long rows, long errors, String error) {
        Figures plus(Figures other) {
            return new Figures(count + other.count, millis + other.millis, rows + other.rows,
                    errors + other.errors, error.isEmpty() ? other.error : error);
        }

        double average() {
            return count == 0 ? 0 : millis / count;
        }
    }

    private static final Pattern LITERAL = Pattern.compile("'(?:[^']|'')*'|(?<![\\w.])\\d+(?:\\.\\d+)?(?![\\w.])");

    static String mask(String sql) {
        return LITERAL.matcher(sql).replaceAll("?").replaceAll("\\s+", " ").strip();
    }

    public List<String> lines() {
        List<String> out = new ArrayList<>();
        out.add(format("%d/%d (%.0f%%)", executed, total, total == 0 ? 0 : executed * 100.0 / total));
        out.add("incomplete=" + incomplete + " writes-skipped=" + writesSkipped);
        statements.forEach((sql, f) -> out.add(format("%d × %.1f ms, rows=%d, errors=%d %s: %s", f.count(),
                f.average(), f.rows(), f.errors(), f.error(), sql)));
        return out;
    }

    /** Le istruzioni più lente (oltre il doppio e di almeno 5 ms), e quelle con righe o errori diversi. */
    public List<String> compare(ReplayReport before) {
        List<String> out = new ArrayList<>(List.of(lines().getFirst()));
        statements.forEach((sql, now) -> {
            Figures was = before.statements.get(sql);
            if (was == null) {
                out.add("+ " + sql);
                return;
            }
            boolean slower = now.average() > 2 * was.average() && now.average() - was.average() >= 5;
            if (slower || now.rows() != was.rows() || now.errors() != was.errors()) {
                out.add(format("%s%.1f → %.1f ms, rows %d → %d, errors %d → %d: %s", slower ? "⚠ " : "",
                        was.average(), now.average(), was.rows(), now.rows(), was.errors(), now.errors(), sql));
            }
        });
        plans.forEach((sql, now) -> {
            String was = before.plans.getOrDefault(sql, "");
            if (!was.isEmpty() && !now.isEmpty() && !was.equals(now)) {
                out.add("plan: " + sql + "\n  " + was + "\n  → " + now);
            }
        });
        before.statements.keySet().stream().filter(sql -> !statements.containsKey(sql))
                .forEach(sql -> out.add("- " + sql));
        return out;
    }

    private static String format(String pattern, Object... values) {
        return String.format(Locale.ROOT, pattern, values);
    }

    public String save() {
        Properties p = new Properties();
        p.setProperty("counts", total + ";" + executed + ";" + incomplete + ";" + writesSkipped);
        statements.forEach((sql, f) -> p.setProperty("sql." + sql,
                f.count() + ";" + f.millis() + ";" + f.rows() + ";" + f.errors() + ";" + f.error()));
        plans.forEach((sql, plan) -> p.setProperty("plan." + sql, plan));
        StringWriter out = new StringWriter();
        try {
            p.store(out, null);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out.toString();
    }

    public static ReplayReport read(String text) {
        Properties p = new Properties();
        try {
            p.load(new StringReader(text));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        String[] counts = p.getProperty("counts", "").split(";");
        if (counts.length != 4) {
            throw new IllegalArgumentException("counts");
        }
        Map<String, Figures> statements = new LinkedHashMap<>();
        Map<String, String> plans = new LinkedHashMap<>();
        for (String key : new java.util.TreeSet<>(p.stringPropertyNames())) {
            if (key.startsWith("plan.")) {
                plans.put(key.substring(5), p.getProperty(key));
            } else if (key.startsWith("sql.")) {
                String[] f = p.getProperty(key).split(";", -1);
                statements.put(key.substring(4), new Figures(Long.parseLong(f[0]), Double.parseDouble(f[1]),
                        Long.parseLong(f[2]), Long.parseLong(f[3]), f[4]));
            }
        }
        return new ReplayReport(Long.parseLong(counts[0]), Long.parseLong(counts[1]), Long.parseLong(counts[2]),
                Long.parseLong(counts[3]), statements, plans);
    }
}
