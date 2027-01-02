package deer.client.engine.load;

import deer.client.engine.trace.TraceMasking;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementKind;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Un carico registrato: le istruzioni di ogni sessione con l'istante, dall'esportazione CSV degli eventi del
 * server o da un CSV {@code session,time,sql}. Quello che non si può rieseguire si conta e si elenca.
 *
 * @param sessions le istruzioni eseguibili di ogni sessione, in ordine
 * @param skipped le istruzioni senza valori o incomplete
 */
public record ReplayWorkload(Map<String, List<Step>> sessions, List<Step> skipped) {
    /** Un'istruzione: l'istante in millisecondi dall'inizio del carico. */
    public record Step(long atMillis, String sql) {}

    private static final Pattern STRING = Pattern.compile("'(?:[^']|'')*'");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.])\\d+(?:\\.\\d+)?(?![\\w.])");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss[.SSS]");
    /** Segnaposto di un parametro di cui la registrazione non ha il valore. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\?|(?<![:\\w]):\\w+|(?i:@P\\d+\\b)|\\$\\d+");
    private static final Pattern QUOTED = Pattern.compile("'(?:[^']|'')*'|\"[^\"]*\"|\\[[^\\]]*\\]|--[^\\n]*|(?s:/\\*.*?\\*/)");

    public int total() {
        return sessions.values().stream().mapToInt(List::size).sum() + skipped.size();
    }

    /** Vero se l'istruzione può scrivere: tutto quello che non è riconosciuto come lettura. */
    public static boolean writes(String sql, SqlFlavor flavor) {
        return deer.client.engine.ScriptRunner.statements(sql, flavor).stream()
                .anyMatch(s -> SqlClassifier.classify(s, flavor) != StatementKind.QUERY);
    }

    public static boolean incomplete(String sql) {
        return sql.isBlank() || sql.endsWith("…") || sql.contains("«nascosto»")
                || PLACEHOLDER.matcher(QUOTED.matcher(sql).replaceAll(" ")).find();
    }

    /**
     * Un carico senza sessioni, orari né pause, da una traccia o dalla cache dei piani: le istruzioni una volta
     * sola, di seguito nell'ordine ricevuto.
     */
    public static ReplayWorkload of(String session, List<String> statements) {
        List<Step> run = new ArrayList<>();
        List<Step> skipped = new ArrayList<>();
        for (String sql : statements) {
            Step step = new Step(0, sql.strip());
            (incomplete(step.sql()) ? skipped : run).add(step);
        }
        Map<String, List<Step>> sessions = new LinkedHashMap<>();
        if (!run.isEmpty()) {
            sessions.put(session, run);
        }
        return new ReplayWorkload(sessions, skipped);
    }

    /** Vero se il file è una traccia di sessione. */
    public static boolean isTrace(String text) {
        return text.contains("PARSING IN CURSOR");
    }

    /**
     * Il carico da salvare, nel formato {@code session,time,sql}: senza password, e a richiesta con i testi
     * sostituiti da {@code '***'} e i numeri da 0, così resta eseguibile ma non porta i valori.
     */
    public String toCsv(boolean mask) {
        StringBuilder out = new StringBuilder("session,time,sql\n");
        LocalDateTime start = LocalDateTime.of(2000, 1, 1, 0, 0);
        sessions.forEach((session, steps) -> steps.forEach(step -> {
            String sql = TraceMasking.sql(step.sql());
            if (mask) {
                sql = STRING.matcher(sql).replaceAll("'***'");
                sql = NUMBER.matcher(sql).replaceAll("0");
            }
            out.append(cell(session)).append(',')
                    .append(TIME.format(start.plusNanos(step.atMillis() * 1_000_000))).append(',')
                    .append(cell(sql)).append('\n');
        }));
        return out.toString();
    }

    private static String cell(String value) {
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    /** @throws IllegalArgumentException se il file non ha le colonne attese */
    public static ReplayWorkload parse(String csv) {
        if (isTrace(csv)) {
            return of("trace", deer.client.db.TraceReport.of(csv.lines()::iterator).statements().stream()
                    .map(s -> s.text).toList());
        }
        List<List<String>> lines = rows(csv);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("CSV");
        }
        List<String> header = lines.getFirst().stream().map(h -> h.strip().toLowerCase(Locale.ROOT)).toList();
        int session = header.indexOf("session");
        int time = header.indexOf("time");
        int sql = header.indexOf("sql");
        if (session < 0 || time < 0 || sql < 0) {
            // L'esportazione degli eventi ha i titoli tradotti: valgono le posizioni.
            if (header.size() != 10) {
                throw new IllegalArgumentException("session,time,sql");
            }
            time = 0;
            session = 2;
            sql = 8;
        }
        record Read(String session, LocalDateTime time, String sql) {}
        List<Read> read = new ArrayList<>();
        for (List<String> line : lines.subList(1, lines.size())) {
            if (line.size() <= Math.max(sql, Math.max(session, time))) {
                continue;
            }
            String text = line.get(sql);
            // L'apice che l'esportazione mette davanti ai valori che un foglio leggerebbe come formule.
            if (text.startsWith("'") && text.length() > 1 && "=+-@".indexOf(text.charAt(1)) >= 0) {
                text = text.substring(1);
            }
            try {
                read.add(new Read(line.get(session), LocalDateTime.parse(line.get(time).replace('T', ' '), TIME),
                        text.strip()));
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(line.get(time), e);
            }
        }
        read.sort(Comparator.comparing(Read::time));
        Map<String, List<Step>> sessions = new LinkedHashMap<>();
        List<Step> skipped = new ArrayList<>();
        for (Read r : read) {
            Step step = new Step(java.time.Duration.between(read.getFirst().time(), r.time()).toMillis(), r.sql());
            if (incomplete(r.sql())) {
                skipped.add(step);
            } else {
                sessions.computeIfAbsent(r.session(), k -> new ArrayList<>()).add(step);
            }
        }
        return new ReplayWorkload(sessions, skipped);
    }

    static List<List<String>> rows(String csv) {
        List<List<String>> out = new ArrayList<>();
        List<String> line = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < csv.length(); i++) {
            char c = csv.charAt(i);
            if (quoted) {
                if (c != '"') {
                    cell.append(c);
                } else if (i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                line.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                line.add(cell.toString());
                cell.setLength(0);
                out.add(line);
                line = new ArrayList<>();
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (!cell.isEmpty() || !line.isEmpty()) {
            line.add(cell.toString());
            out.add(line);
        }
        return out;
    }
}
