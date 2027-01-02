package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.InvisibleIndexes.Leftover;
import deer.client.db.advisor.InvisibleIndexes.Trial;
import deer.client.db.advisor.QueryPlans;
import deer.client.engine.DatabaseSession;
import deer.client.engine.InvisibleIndexTrial;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La prova di un indice invisibile (ADR 0047): mostra lo script, lo spazio e gli
 * avvisi, chiede conferma ogni volta e dice i costi prima e dopo. A ogni
 * apertura cerca gli indici di prova rimasti.
 */
public final class InvisibleIndexWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final String createSql;
    private final List<InvisibleIndexTrial.Query> queries;
    private final TextArea script = A11y.name(new TextArea(), I18n.t("admin.prova.script"));
    private final TextArea output = A11y.name(new TextArea(), I18n.t("admin.prova.result"));
    private final TextArea rest = A11y.name(new TextArea(), I18n.t("admin.prova.leftovers"));
    private final Label status = new Label();
    private final ProgressIndicator progress = A11y.name(new ProgressIndicator(), I18n.t("admin.prova.title"));
    private final Button run = new Button(I18n.t("admin.prova.run"));
    private final Button cancel = new Button(I18n.t("ai.trial.cancel"));
    private final Button remove = new Button(I18n.t("admin.prova.remove"));
    private final VBox leftoversBox;
    private final Stage stage;
    private InvisibleIndexTrial trial;
    private Trial prepared;
    private List<Leftover> leftovers = List.of();

    private InvisibleIndexWindow(AppContext app, ConnectionProfile profile, String createSql,
            List<InvisibleIndexTrial.Query> queries) {
        this.app = app;
        this.profile = profile;
        this.createSql = createSql;
        this.queries = List.copyOf(queries);
        for (TextArea area : List.of(script, output, rest)) {
            area.setEditable(false);
            area.getStyleClass().addAll("output", "mono");
        }
        rest.setPrefRowCount(3);
        output.setWrapText(true);
        status.setWrapText(true);
        status.setMinHeight(Region.USE_PREF_SIZE);
        progress.setPrefSize(20, 20);
        run.getStyleClass().add("accent");
        run.setDisable(true);
        run.setOnAction(e -> confirmAndRun());
        cancel.setDisable(true);
        cancel.setOnAction(e -> trial.cancel());
        remove.setOnAction(e -> confirmAndRemove());
        Button close = new Button(I18n.t("ai.close"));
        Label heading = new Label(I18n.t("admin.prova.leftovers"));
        heading.setWrapText(true);
        leftoversBox = new VBox(6, heading, rest, remove);
        shown(leftoversBox, false);
        HBox top = new HBox(8, progress, status);
        top.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(status, Priority.ALWAYS);
        VBox root = new VBox(8, leftoversBox, script, top, output, new HBox(8, run, cancel, close));
        root.setPadding(new Insets(10));
        VBox.setVgrow(output, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("admin.prova.title"), root, 860, 640);
        close.setOnAction(e -> stage.close());
        // Chiudere durante la prova la annulla: l'indice si toglie comunque.
        stage.setOnHidden(e -> {
            if (trial != null) {
                trial.cancel();
            }
        });
    }

    /** Vero se il motore sa provare un indice invisibile. */
    static boolean supported(DatabasePlugin plugin) {
        return plugin.admin().queryPlans().flatMap(QueryPlans::invisibleIndexes).isPresent();
    }

    /** Apre la finestra: cerca gli indici rimasti e prepara lo script, senza creare niente. */
    static void show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String createSql,
            List<InvisibleIndexTrial.Query> queries) {
        new InvisibleIndexWindow(app, profile, createSql, queries).load();
    }

    private void load() {
        busy(true);
        status.setText(I18n.t("admin.prova.preparing"));
        prepared = null;
        Fx.on(app.sessions().connect(profile), this::prepare, this::failed);
    }

    private void prepare(DatabaseSession session) {
        trial = new InvisibleIndexTrial(session);
        Fx.on(trial.leftovers(), found -> {
            leftovers = found;
            shown(leftoversBox, !found.isEmpty());
            rest.setText(found.stream().map(l -> l.drop() + ";").collect(Collectors.joining("\n")));
            remove.setDisable(refusal() != null);
        }, this::failed);
        String refused = refused();
        if (refused != null) {
            busy(false);
            status.setText(refused);
            return;
        }
        Fx.on(trial.prepare(createSql), t -> {
            prepared = t;
            script.setText(String.join(";\n", t.setup(), t.create(), t.use(), t.drop()) + ";");
            busy(false);
            status.setText(warnings(t));
        }, this::failed);
    }

    /** Il motivo del rifiuto, guardando tutte le sessioni aperte di questa connessione. */
    private InvisibleIndexTrial.Refusal refusal() {
        boolean transaction = app.sessions().all().stream()
                .anyMatch(s -> s.profile().id().equals(profile.id()) && s.hasOpenTransaction());
        DatabaseSession session = app.sessions().session(profile.id()).orElse(null);
        return InvisibleIndexTrial.refusal(session == null ? profile : session.profile(), transaction);
    }

    private String refused() {
        InvisibleIndexTrial.Refusal refusal = refusal();
        if (refusal == null) {
            return null;
        }
        String key = "admin.prova.refused." + refusal.name();
        return I18n.t(key);
    }

    private static String warnings(Trial t) {
        List<String> lines = new ArrayList<>();
        lines.add(t.bytes() < 0 ? I18n.t("admin.prova.sizeUnknown")
                : I18n.t("admin.effect.size", QueryAdvisorPane.bytes(t.bytes())));
        lines.add(I18n.t("admin.prova.warnWrites"));
        lines.add(I18n.t(t.online() ? "admin.prova.warnOnline" : "admin.prova.warnOffline"));
        lines.add(I18n.t("admin.prova.warnCommit"));
        return String.join("\n", lines);
    }

    private void confirmAndRun() {
        String refused = refused();
        if (refused != null) {
            status.setText(refused);
            return;
        }
        Trial t = prepared;
        if (t == null || !Fx.confirm(I18n.t("admin.prova.title"), script.getText() + "\n\n" + warnings(t))) {
            return;
        }
        // Ogni prova ha un nome nuovo e una conferma sua.
        prepared = null;
        busy(true);
        cancel.setDisable(false);
        status.setText(I18n.t("admin.prova.running"));
        trial = new InvisibleIndexTrial(app.sessions().session(profile.id()).orElseThrow());
        Fx.on(trial.run(t, queries), r -> {
            output.setText(describe(r, t));
            load();
        }, this::failed);
    }

    private static String describe(InvisibleIndexTrial.Result r, Trial t) {
        List<String> lines = new ArrayList<>();
        if (r.dropFailure() != null) {
            lines.add(I18n.t("admin.prova.dropFailed", Fx.message(r.dropFailure())) + "\n" + t.drop() + ";");
        } else {
            lines.add(I18n.t("admin.prova.dropped", t.index()));
        }
        if (r.failure() != null) {
            lines.add(I18n.t("advisor.failed", Fx.message(r.failure())));
        }
        for (InvisibleIndexTrial.Cost c : r.costs()) {
            String outcome = c.error() != null ? I18n.t("admin.analysis.failed", Fx.message(c.error()))
                    : c.after() < 0 ? I18n.t("admin.effect.notRead")
                    : I18n.t(c.used() ? "admin.prova.used" : "admin.prova.unused",
                            QueryAdvisorPane.number(c.before()), QueryAdvisorPane.number(c.after()));
            lines.add(outcome + "\n" + SlowQueriesPane.preview(c.query().sql()));
        }
        return String.join("\n\n", lines);
    }

    private void confirmAndRemove() {
        if (refusal() != null || !Fx.confirm(I18n.t("admin.prova.remove"), rest.getText())) {
            return;
        }
        busy(true);
        Fx.on(trial.drop(leftovers), done -> load(), this::failed);
    }

    private void failed(Throwable e) {
        busy(false);
        status.setText(I18n.t("advisor.failed", Fx.message(e)));
    }

    private void busy(boolean busy) {
        shown(progress, busy);
        run.setDisable(busy || prepared == null);
        cancel.setDisable(true);
        if (busy) {
            remove.setDisable(true);
        }
    }

    private static void shown(Region node, boolean shown) {
        node.setVisible(shown);
        node.setManaged(shown);
    }
}
