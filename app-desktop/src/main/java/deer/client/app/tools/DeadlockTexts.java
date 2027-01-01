package deer.client.app.tools;

import deer.client.analysis.deadlock.Deadlocks;
import deer.client.app.ExplanationTexts;
import deer.client.app.I18n;
import deer.client.db.deadlock.DeadlockReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Il racconto in parole di un deadlock: lo stesso contenuto del disegno. */
final class DeadlockTexts {
    private DeadlockTexts() {}

    static String process(DeadlockReport.Process p) {
        return p.thread() == 0 ? I18n.t("deadlock.session", p.session())
                : I18n.t("deadlock.thread", p.session(), String.valueOf(p.thread()));
    }

    static String resource(DeadlockReport.Resource r) {
        if (r.object().isEmpty()) {
            return r.type();
        }
        return r.index().isEmpty() ? r.object() : r.object() + " (" + r.index() + ")";
    }

    static String text(DeadlockReport report) {
        StringBuilder out = new StringBuilder();
        out.append(I18n.t("deadlock.text.time", report.time())).append('\n');
        out.append(I18n.t("deadlock.text.victims", String.join(", ", report.victims()))).append('\n');
        out.append(I18n.t("deadlock.text.databases", String.join(", ", report.databases()))).append("\n\n");
        out.append(I18n.t("deadlock.text.story")).append('\n');
        for (DeadlockReport.Process p : report.processes()) {
            out.append('\n').append(process(p));
            if (p.victim()) {
                out.append(" · ").append(I18n.t("deadlock.victim"));
            }
            out.append('\n');
            List<String> context = new ArrayList<>(List.of(p.login(), p.host(), p.application(), p.isolation()));
            context.removeIf(String::isEmpty);
            if (!context.isEmpty()) {
                out.append("  ").append(String.join(" · ", context)).append('\n');
            }
            // Prima ciò che aveva, poi ciò che ha chiesto: l'ordine in cui l'ha fatto.
            for (DeadlockReport.Resource r : report.resources()) {
                r.owners().stream().filter(l -> l.process().equals(p.id())).forEach(l -> out.append("  ")
                        .append(I18n.t("deadlock.text.owns", resource(r), l.mode())).append('\n'));
            }
            for (DeadlockReport.Resource r : report.resources()) {
                r.waiters().stream().filter(l -> l.process().equals(p.id())).forEach(l -> out.append("  ")
                        .append(I18n.t("deadlock.text.waits", resource(r), l.mode(), holders(report, r))).append('\n'));
            }
            out.append("  ").append(I18n.t("deadlock.text.statement")).append('\n');
            p.statement().lines().forEach(line -> out.append("    ").append(line).append('\n'));
            if (!p.batch().isEmpty() && !p.batch().equals(p.statement())) {
                out.append("  ").append(I18n.t("deadlock.text.batch")).append('\n');
                p.batch().lines().forEach(line -> out.append("    ").append(line).append('\n'));
            }
        }
        report.resources().forEach(r -> r.unresolved().ifPresent(why -> out.append('\n')
                .append(I18n.t("deadlock.text.unresolved", r.object(), ExplanationTexts.text(why)))));
        out.append("\n\n").append(I18n.t("deadlock.text.remedies")).append('\n');
        for (Deadlocks.Remedy remedy : Deadlocks.remedies(report)) {
            String key = "deadlock.remedy." + remedy.name().toLowerCase(Locale.ROOT);
            out.append("- ").append(I18n.t(key)).append('\n');
        }
        return out.toString();
    }

    private static String holders(DeadlockReport report, DeadlockReport.Resource r) {
        List<String> out = r.owners().stream().flatMap(l -> report.processes().stream()
                .filter(p -> p.id().equals(l.process())).map(DeadlockTexts::process)).distinct().toList();
        return out.isEmpty() ? "?" : String.join(", ", out);
    }
}
