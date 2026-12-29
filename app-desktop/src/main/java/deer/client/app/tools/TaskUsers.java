package deer.client.app.tools;

import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.automation.AutomationTexts;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Chi esegue da solo un'attività salvata, cercandola per nome: le pianificazioni e le attività composte. */
final class TaskUsers {
    private TaskUsers() {}

    /** Una riga per ognuno; se i loro file non si leggono, il motivo. Si legge nella coda del pianificatore. */
    static CompletableFuture<List<String>> of(Automation automation, String task) {
        return automation.files().submit(() -> lines(automation.schedules().all(), automation.composites().all(), task))
                .exceptionally(e -> List.of(Fx.message(e)));
    }

    static List<String> lines(List<ScheduledJob> jobs, List<CompositeTask> composites, String task) {
        List<String> out = new ArrayList<>();
        for (ScheduledJob j : jobs) {
            if (j.target() == ScheduledJob.Target.SAVED_TASK && j.targetName().equals(task)) {
                out.add(I18n.t("sched.tab") + ": " + AutomationTexts.schedule(j.schedule())
                        + (j.enabled() ? "" : " (" + I18n.t("sched.off") + ")"));
            }
        }
        for (CompositeTask c : composites) {
            if (c.steps().stream().anyMatch(s -> (s.kind() == CompositeTask.Kind.EXPORT
                    || s.kind() == CompositeTask.Kind.TRANSFER) && s.taskName().equals(task))) {
                out.add(I18n.t("comp.tab") + ": " + c.name());
            }
        }
        return out;
    }
}
