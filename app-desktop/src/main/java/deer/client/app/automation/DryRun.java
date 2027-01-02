package deer.client.app.automation;

import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.send.SendStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.connections.ConnectionGroups;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** La prova a vuoto: che cosa farebbe l'attività, senza eseguire né scrivere nulla. */
final class DryRun {

    private DryRun() {}

    static void show(AppContext app, CompositeTask task) {
        String title = I18n.t("comp.dryRun");
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return String.join("\n", plan(app, task));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), text -> Fx.info(title, text), e -> Fx.error(title, e));
    }

    private static List<String> plan(AppContext app, CompositeTask task) throws IOException {
        var config = app.platform().directories().config();
        var groups = new ConnectionGroups(config).all();
        var sends = new SendStore(config);
        List<String> out = new ArrayList<>();
        int number = 0;
        for (CompositeTask.Step s : task.steps()) {
            out.add(++number + ". " + AutomationTexts.step(s));
            if (!s.condition().isEmpty()) {
                out.add("    " + I18n.t("comp.condition") + " " + s.condition());
            }
            if (!s.forEach().isEmpty()) {
                out.add("    " + I18n.t("comp.forEach") + " " + s.forEach());
            }
            List<String> ids = s.connectionId().startsWith("group:")
                    ? groups.stream().filter(g -> g.name().equals(s.connectionId().substring(6)))
                            .flatMap(g -> g.members().stream()).toList()
                    : s.connectionId().isEmpty() ? List.of() : List.of(s.connectionId());
            for (String id : ids) {
                out.add("    → " + app.connections().byId(id)
                        .map((ConnectionProfile p) -> p.name() + " (" + p.environment() + ")")
                        .orElseGet(() -> I18n.t("task.connectionNotFound", id)));
            }
            if (!s.sql().isEmpty() && s.kind() != CompositeTask.Kind.SEND) {
                out.add("    " + s.sql().strip());
            }
            if (s.kind() == CompositeTask.Kind.SCRIPT && !s.file().contains("${") && !exists(s.file())) {
                out.add("    " + I18n.t("send.noFile", s.file()));
            }
            if (s.kind() == CompositeTask.Kind.SEND) {
                out.add("    → " + sends.byName(s.taskName())
                        .map(d -> d.target() + (d.enabled() ? "" : " · " + I18n.t("send.off", d.name())))
                        .orElseGet(() -> I18n.t("send.notFound", s.taskName())));
            }
        }
        return out;
    }

    private static boolean exists(String file) {
        try {
            return Files.isRegularFile(Path.of(file));
        } catch (InvalidPathException e) {
            return false;
        }
    }
}
