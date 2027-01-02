package deer.client.analysis.codescan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Il rapporto di una scansione: si salva come testo a tabulazioni e si confronta con il precedente. */
public final class ScanReport {
    private static final String HEADER = "file\tline\tlevel\treason\tsql";

    private ScanReport() {}

    public static String save(CodeScanner.Result result) {
        StringBuilder out = new StringBuilder(HEADER).append('\n');
        result.queries().forEach(q -> out.append(q.file()).append('\t').append(q.line()).append('\t')
                .append(q.level()).append('\t').append(q.reason()).append('\t').append(q.sql()).append('\n'));
        result.skipped().forEach(s -> out.append("#skipped\t").append(s).append('\n'));
        return out.toString();
    }

    /** @throws IllegalArgumentException se il testo non è un rapporto di una scansione */
    public static CodeScanner.Result read(String text) {
        List<String> lines = text.lines().toList();
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) {
            throw new IllegalArgumentException(HEADER);
        }
        List<CodeScanner.Query> queries = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.startsWith("#skipped\t")) {
                skipped.add(line.substring(9));
                continue;
            }
            String[] c = line.split("\t", 5);
            if (c.length == 5) {
                queries.add(new CodeScanner.Query(c[0], Integer.parseInt(c[1]), CodeScanner.Level.valueOf(c[2]),
                        c[3], c[4]));
            }
        }
        return new CodeScanner.Result(queries, skipped);
    }

    /**
     * Le differenze: {@code +} nuova, {@code ~} cambiata (stesso file, testo diverso), {@code -} sparita. Una
     * query spostata di riga e non cambiata non compare.
     */
    public static List<String> compare(CodeScanner.Result before, CodeScanner.Result now) {
        Map<String, List<CodeScanner.Query>> gone = new HashMap<>();
        before.queries().forEach(q -> gone.computeIfAbsent(q.file(), f -> new ArrayList<>()).add(q));
        List<CodeScanner.Query> fresh = new ArrayList<>();
        for (CodeScanner.Query q : now.queries()) {
            var old = gone.getOrDefault(q.file(), new ArrayList<>());
            var same = old.stream().filter(o -> o.sql().equals(q.sql())).findFirst();
            if (same.isPresent()) {
                old.remove(same.get());
            } else {
                fresh.add(q);
            }
        }
        List<String> out = new ArrayList<>();
        for (CodeScanner.Query q : fresh) {
            var old = gone.getOrDefault(q.file(), new ArrayList<>());
            boolean changed = !old.isEmpty();
            if (changed) {
                // Fra quelle sparite dallo stesso file, la più vicina di riga.
                old.remove(old.stream().min(java.util.Comparator.comparingInt(o -> Math.abs(o.line() - q.line())))
                        .orElseThrow());
            }
            out.add((changed ? "~ " : "+ ") + line(q));
        }
        gone.values().stream().flatMap(List::stream).map(q -> "- " + line(q)).sorted().forEach(out::add);
        return out;
    }

    public static String line(CodeScanner.Query q) {
        return q.file() + ":" + q.line() + " [" + q.level() + (q.reason().isEmpty() ? "" : " " + q.reason()) + "] "
                + q.sql();
    }
}
