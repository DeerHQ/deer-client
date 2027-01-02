package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PolicyStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** I criteri valutati a richiesta su più server: esiti separati per server, correzioni una alla volta. */
final class PolicyWindow {
    private record Line(ConnectionProfile server, PolicyStore.Result result, String error) {}

    private final AppContext app;
    private final PolicyStore store;
    private final Map<CheckBox, ConnectionProfile> servers = new LinkedHashMap<>();
    private final TableView<Line> table = new TableView<>();
    private final Label status = new Label();
    private final Button run = new Button(I18n.t("policy.run"));
    private final Button fix = new Button(I18n.t("policy.fix"));
    private final Button preview = new Button(I18n.t("policy.preview"));
    private int pending;

    private PolicyWindow(AppContext app, PolicyStore store) {
        this.app = app;
        this.store = store;
    }

    static void show(AppContext app, ConnectionProfile current, PolicyStore store) {
        new PolicyWindow(app, store).build(current);
    }

    private void build(ConnectionProfile current) {
        FlowPane choices = new FlowPane(10, 6);
        app.sqlConnections().stream().filter(p -> p.driverId().equals(current.driverId())).forEach(p -> {
            CheckBox box = new CheckBox(p.name());
            box.setSelected(p.id().equals(current.id()));
            servers.put(box, p);
            choices.getChildren().add(box);
        });
        column("policy.server", 140, l -> l.server().name());
        column("policy.policy", 160, l -> l.result() == null ? "" : l.result().policy());
        column("policy.target", 180, l -> l.result() == null ? "" : l.result().target());
        column("policy.outcome", 260, l -> l.result() == null ? l.error()
                : I18n.t(outcomeKey(l.result().outcome())) + (l.result().reason() == null ? ""
                        : ": " + ExplanationTexts.text(l.result().reason())));
        column("policy.expected", 220, l -> l.result() == null ? "" : l.result().expected());
        column("policy.found", 180, l -> l.result() == null ? "" : l.result().found());
        A11y.name(table, I18n.t("policy.evaluate"));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> enable());
        run.setOnAction(e -> evaluate());
        fix.setOnAction(e -> fix());
        status.setWrapText(true);
        preview.setOnAction(e -> preview());
        VBox root = new VBox(8, choices, new FlowPane(8, 6, run, preview, fix), table, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(table, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("policy.evaluate"), root, 1100, 620);
        HelpContext.tag(stage, HelpTopic.SERVER_TOOLS);
        enable();
    }

    private static String outcomeKey(PolicyStore.Outcome outcome) {
        String key = "policy.outcome." + outcome.name().toLowerCase(java.util.Locale.ROOT);
        return key;
    }

    private void column(String key, double width, java.util.function.Function<Line, String> value) {
        TableColumn<Line, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    private void enable() {
        Line line = table.getSelectionModel().getSelectedItem();
        run.setDisable(pending > 0);
        preview.setDisable(pending > 0 || table.getItems().stream()
                .noneMatch(l -> l.result() != null && !l.result().fix().isEmpty()));
        fix.setDisable(pending > 0 || line == null || line.result() == null || line.result().fix().isEmpty()
                || InstanceWindow.offReason(line.server()) != null);
    }

    private void evaluate() {
        List<ConnectionProfile> chosen = new ArrayList<>();
        servers.forEach((box, p) -> {
            if (box.isSelected()) {
                chosen.add(p);
            }
        });
        table.getItems().clear();
        status.setText("");
        pending = chosen.size();
        enable();
        for (ConnectionProfile server : chosen) {
            // Ogni server per conto suo: uno che non risponde non ferma gli altri.
            Fx.on(app.sessions().connect(server).thenCompose(s -> s.readAside(store::evaluate)), results -> {
                results.forEach(r -> table.getItems().add(new Line(server, r, "")));
                done();
            }, e -> {
                table.getItems().add(new Line(server, null, Fx.message(e)));
                done();
            });
        }
    }

    private void done() {
        pending--;
        status.setText(I18n.t("admin.view.count", table.getItems().size()));
        enable();
    }

    /** Tutte le correzioni proposte, da leggere: si applicano poi una alla volta, ognuna con la sua conferma. */
    private void preview() {
        StringBuilder script = new StringBuilder();
        for (Line l : table.getItems()) {
            if (l.result() != null && !l.result().fix().isEmpty()) {
                script.append(deer.client.db.SqlComment.text(l.server().name() + " · " + l.result().policy() + " · "
                        + l.result().target())).append('\n').append(l.result().fix()).append("\n\n");
            }
        }
        javafx.scene.control.TextArea text = new javafx.scene.control.TextArea(script.toString());
        text.setEditable(false);
        A11y.name(text, I18n.t("policy.preview"));
        Stage stage = AdminWindows.open(I18n.t("policy.preview"), new VBox(text), 700, 450);
        VBox.setVgrow(text, Priority.ALWAYS);
        HelpContext.tag(stage, HelpTopic.SERVER_TOOLS);
    }

    private void fix() {
        Line line = table.getSelectionModel().getSelectedItem();
        String sql = line.result().fix();
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("admin") || !Fx.confirm(I18n.t("policy.fix"),
                SqlActionDialog.confirmRun(app, line.server()) + "\n" + sql)) {
            return;
        }
        Fx.on(app.sessions().connect(line.server()).thenCompose(s -> s.admin()
                .run(List.of(AdminStatement.of(sql)), true, x -> { })), done -> evaluate(),
                e -> status.setText(Fx.message(e)));
    }
}
