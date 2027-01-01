package deer.client.analysis.monitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** L'esito dei controlli di salute, da salvare e da confrontare con il precedente. */
public record HealthReport(String when, List<Result> results) {

    public enum Status {
        PASSED, FAILED, NOT_RUN
    }

    /** Un problema: oggetto e valore letto. */
    public record Problem(String object, String value) {}

    /** L'esito di un controllo; {@code detail} è il permesso che manca con l'errore del server. */
    public record Result(String check, String area, Status status, List<Problem> problems, String detail) {}

    /** Un problema in un controllo. */
    public record Finding(String check, String object) {}

    /** Problemi nuovi, risolti e rimasti rispetto a un rapporto precedente. */
    public record Change(List<Finding> added, List<Finding> resolved, List<Finding> remaining) {}

    private Set<Finding> findings() {
        return results.stream().flatMap(r -> r.problems().stream().map(p -> new Finding(r.check(), p.object())))
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    /** Un controllo non eseguito adesso non risolve niente: i suoi problemi restano. */
    public Change since(HealthReport previous) {
        Set<String> notRun = results.stream().filter(r -> r.status() == Status.NOT_RUN).map(Result::check)
                .collect(Collectors.toSet());
        Set<Finding> now = findings();
        Set<Finding> before = previous.findings();
        List<Finding> added = now.stream().filter(f -> !before.contains(f)).toList();
        List<Finding> resolved = before.stream()
                .filter(f -> !now.contains(f) && !notRun.contains(f.check())).toList();
        List<Finding> remaining = new ArrayList<>(before);
        remaining.removeIf(resolved::contains);
        return new Change(added, resolved, remaining);
    }

    /** Una riga per esito e per problema, campi separati da tabulazioni. */
    public String serialize() {
        StringBuilder out = new StringBuilder(clean(when)).append('\n');
        for (Result r : results) {
            out.append(String.join("\t", "R", r.check(), r.area(), r.status().name(), clean(r.detail()))).append('\n');
            for (Problem p : r.problems()) {
                out.append(String.join("\t", "P", clean(p.object()), clean(p.value()))).append('\n');
            }
        }
        return out.toString();
    }

    public static HealthReport parse(String text) {
        String[] lines = text.split("\n");
        List<Result> results = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String[] f = lines[i].split("\t", -1);
            if (f.length == 5 && f[0].equals("R")) {
                results.add(new Result(f[1], f[2], Status.valueOf(f[3]), new ArrayList<>(), f[4]));
            } else if (f.length == 3 && f[0].equals("P") && !results.isEmpty()) {
                results.getLast().problems().add(new Problem(f[1], f[2]));
            }
        }
        return new HealthReport(lines[0], results);
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}
