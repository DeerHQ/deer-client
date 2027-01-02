package deer.client.analysis.deadlock;

import deer.client.db.deadlock.DeadlockReport;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Ciò che si ricava dai rapporti: i deadlock uguali insieme e i rimedi da valutare. */
public final class Deadlocks {
    private static final Pattern LITERAL = Pattern.compile("'(?:[^']|'')*'|(?<![\\w@#])\\d+(?:\\.\\d+)?");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    private Deadlocks() {}

    /** Deadlock uguali, dal più recente. */
    public record Group(List<DeadlockReport> cases) {
        public Group {
            cases = List.copyOf(cases);
        }

        public DeadlockReport latest() {
            return cases.getFirst();
        }

        /** L'ora del caso più vecchio. */
        public String first() {
            return cases.getLast().time();
        }

        public String last() {
            return cases.getFirst().time();
        }
    }

    /** Un rimedio da valutare: non si applica mai da solo. */
    public enum Remedy {
        SAME_ORDER, ROW_VERSIONS, LOWER_ISOLATION, PARALLELISM, COVERING_INDEX, SHORT_TRANSACTIONS, RETRY
    }

    /** Raggruppa i deadlock con le stesse istruzioni sulle stesse risorse, i gruppi dal più recente. */
    public static List<Group> group(List<DeadlockReport> reports) {
        Map<String, List<DeadlockReport>> groups = new LinkedHashMap<>();
        reports.stream().sorted(Comparator.comparing(DeadlockReport::time).reversed())
                .forEach(r -> groups.computeIfAbsent(signature(r), k -> new ArrayList<>()).add(r));
        return groups.values().stream().map(Group::new).toList();
    }

    /**
     * Che cosa rende due deadlock lo stesso: per ogni processo l'istruzione
     * senza i valori, che cosa aveva e che cosa aspettava. Non contano le
     * sessioni, le righe toccate né chi è stato annullato.
     */
    static String signature(DeadlockReport report) {
        List<String> processes = new ArrayList<>();
        for (DeadlockReport.Process p : report.processes()) {
            List<String> locks = new ArrayList<>();
            for (DeadlockReport.Resource r : report.resources()) {
                String name = r.type() + " " + r.object() + " " + r.index();
                r.owners().stream().filter(l -> l.process().equals(p.id()))
                        .forEach(l -> locks.add("has " + name + " " + l.mode()));
                r.waiters().stream().filter(l -> l.process().equals(p.id()))
                        .forEach(l -> locks.add("wants " + name + " " + l.mode()));
            }
            locks.sort(null);
            processes.add(normalize(p.statement()) + " " + locks);
        }
        processes.sort(null);
        return String.join("\n", processes);
    }

    private static String normalize(String statement) {
        return SPACE.matcher(LITERAL.matcher(statement).replaceAll("?")).replaceAll(" ").strip()
                .toLowerCase(java.util.Locale.ROOT);
    }

    /** I rimedi che hanno senso per questo deadlock. */
    public static Set<Remedy> remedies(DeadlockReport report) {
        Set<Remedy> out = new LinkedHashSet<>();
        List<DeadlockReport.Resource> locked = report.resources().stream().filter(r -> !r.object().isEmpty()).toList();
        long sessions = report.processes().stream().map(DeadlockReport.Process::session).distinct().count();
        if (report.resources().stream().anyMatch(r -> "exchangeEvent".equalsIgnoreCase(r.type())
                || "threadpool".equalsIgnoreCase(r.type())) || sessions < report.processes().size()) {
            out.add(Remedy.PARALLELISM);
        }
        if (sessions > 1 && locked.size() > 1) {
            out.add(Remedy.SAME_ORDER);
        }
        if (locked.size() > 1 && locked.stream().map(DeadlockReport.Resource::object).distinct().count() == 1
                && locked.stream().map(DeadlockReport.Resource::index).distinct().count() > 1) {
            out.add(Remedy.COVERING_INDEX);
        }
        if (report.resources().stream().flatMap(r -> r.waiters().stream())
                .anyMatch(l -> "S".equals(l.mode()) || "IS".equals(l.mode()))) {
            out.add(Remedy.ROW_VERSIONS);
        }
        if (report.processes().stream().anyMatch(p -> p.isolation().startsWith("serializable")
                || p.isolation().startsWith("repeatable"))) {
            out.add(Remedy.LOWER_ISOLATION);
        }
        out.add(Remedy.SHORT_TRANSACTIONS);
        out.add(Remedy.RETRY);
        return out;
    }
}
