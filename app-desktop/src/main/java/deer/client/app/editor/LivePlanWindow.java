package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.sqleditor.PlanTree;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.LivePlanSource;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Il piano di una query mentre gira, letto a intervalli da una connessione
 * separata. Chiuderla ferma le letture e non tocca la query. Mostra conteggi,
 * non percentuali: le righe attese sono solo una stima.
 */
public final class LivePlanWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final LivePlanSource source;
    private final String sessionId;
    private final PlanDiagramView diagram = new PlanDiagramView();
    private final Label status = new Label();
    private final CheckBox reading = new CheckBox(I18n.t("plan.live.reading"));
    private final Spinner<Integer> seconds = new Spinner<>(1, 60, 2);
    private FxPeriodic timer;
    private boolean loading;

    private LivePlanWindow(AppContext app, ConnectionProfile profile, LivePlanSource source, String sessionId) {
        this.app = app;
        this.profile = profile;
        this.source = source;
        this.sessionId = sessionId;
    }

    /**
     * Apre la finestra sulla sessione indicata, se il motore pubblica i conteggi.
     *
     * @param sessionId l'identificatore della sessione sul server
     */
    public static void show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String sessionId) {
        plugin.livePlan().ifPresent(source -> new LivePlanWindow(app, profile, source, sessionId).open());
    }

    private void open() {
        reading.setSelected(true);
        reading.selectedProperty().addListener((o, a, b) -> restart());
        A11y.name(seconds, I18n.t("plan.live.interval"));
        seconds.setPrefWidth(75);
        seconds.valueProperty().addListener((o, a, b) -> restart());
        Label interval = new Label(I18n.t("plan.live.interval"));
        interval.setLabelFor(seconds);
        status.setWrapText(true);
        HBox bar = new HBox(8, reading, interval, seconds);
        VBox top = new VBox(4, bar, status);
        top.setPadding(new Insets(8));
        BorderPane root = new BorderPane(diagram);
        root.setTop(top);
        ExecutionStyles.apply(root);
        Scene scene = new Scene(root, 1000, 620);
        ExecutionStyles.style(scene);
        Stage stage = new Stage();
        stage.setScene(scene);
        stage.setTitle(I18n.t("plan.live.title") + " · " + profile.name() + " · " + sessionId);
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
        HelpContext.tag(stage, HelpTopic.PLAN);
        stage.setOnHidden(e -> stop());
        stage.show();
        read();
        restart();
    }

    private void stop() {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    private void restart() {
        stop();
        if (reading.isSelected()) {
            timer = new FxPeriodic(Duration.ofSeconds(Math.max(1, seconds.getValue())), this::read);
            timer.play();
        }
    }

    private void read() {
        if (loading || !reading.isSelected()) {
            return;
        }
        loading = true;
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.liveSteps(sessionId)), steps -> {
            loading = false;
            show(steps);
        }, e -> {
            loading = false;
            Throwable cause = e;
            while (cause != null && !(cause instanceof SQLException)) {
                cause = cause.getCause();
            }
            if (cause instanceof SQLException sql && source.denied(sql)) {
                reading.setSelected(false);
                status.setText(I18n.t("plan.live.denied", source.permission()));
            } else {
                status.setText(Fx.message(e));
            }
        });
    }

    private void show(List<LivePlanSource.Step> steps) {
        if (steps.isEmpty()) {
            // L'ultima lettura resta a schermo.
            status.setText(I18n.t("plan.live.nothing"));
            return;
        }
        Map<Integer, PlanTree.Node> byId = new HashMap<>();
        List<PlanTree.Node> roots = new ArrayList<>();
        int done = 0;
        int running = 0;
        int pending = 0;
        for (LivePlanSource.Step s : steps) {
            boolean measured = s.state() != LivePlanSource.State.UNMEASURED;
            PlanTree.Node node = new PlanTree.Node(s.operation(), "",
                    s.estimateRows() < 0 ? "" : String.valueOf(Math.round(s.estimateRows())),
                    measured ? String.valueOf(s.rows()) : "");
            String key = "plan.live.state." + s.state().name();
            node.details().add(I18n.t(key));
            if (measured) {
                node.details().add(I18n.t("plan.live.elapsed", String.valueOf(s.elapsedMillis())));
            }
            PlanTree.Node parent = byId.get(s.parent());
            (parent == null ? roots : parent.children()).add(node);
            byId.put(s.id(), node);
            switch (s.state()) {
                case DONE -> done++;
                case RUNNING -> running++;
                case PENDING -> pending++;
                case UNMEASURED -> { }
            }
        }
        // Lo stato va anche nel nome dell'operazione, così si vede senza aprire i dettagli.
        diagram.show(List.of(labelled(roots)), List.of(""));
        status.setText(I18n.t("plan.live.progress", done, running, pending));
    }

    private static List<PlanTree.Node> labelled(List<PlanTree.Node> nodes) {
        return nodes.stream().map(n -> {
            PlanTree.Node out = new PlanTree.Node("[" + n.details().getFirst() + "] " + n.operation(), n.cost(),
                    n.rows(), n.actualRows());
            out.details().addAll(n.details());
            out.children().addAll(labelled(n.children()));
            return out;
        }).toList();
    }
}
