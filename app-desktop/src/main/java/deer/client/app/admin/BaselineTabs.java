package deer.client.app.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.engine.TextRows;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PlanBaselines;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Le schede dei motori con piani approvati: piani in memoria, outline e, con la licenza, consulenti e profili. */
final class BaselineTabs {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final PlanBaselines baselines;
    private final Consumer<String> openInEditor;
    private final Label status;
    private final AdvisorLicence licence;
    private final TextField search = A11y.name(new TextField(), I18n.t("plans.search"));
    private final TableView<List<String>> cursors = table("plans.tab.cursors", "plans.queryId", "plans.planId",
            "plans.executions", "plans.duration", "plans.query");
    private final TableView<List<String>> outlines = table("plans.tab.outlines", "plans.guide.scope",
            "plans.guide.name", "plans.category", "plans.used", "plans.state");
    private final TableView<List<String>> profiles = table("plans.tab.advisors", "plans.guide.name", "plans.state",
            "plans.forceMatching", "plans.created", "plans.query");

    BaselineTabs(AppContext app, ConnectionProfile profile, PlanBaselines baselines, Consumer<String> openInEditor,
            Label status) {
        this.app = app;
        this.profile = profile;
        this.baselines = baselines;
        this.openInEditor = openInEditor;
        this.status = status;
        this.licence = new AdvisorLicence(app.platform().directories().data());
    }

    /** I pulsanti da aggiungere alla scheda dei piani, per il piano scelto (identificativi di query e piano). */
    List<Button> planButtons(Consumer<Consumer<List<String>>> selected, Runnable reload) {
        List<Button> out = new ArrayList<>();
        out.add(writing("plans.guide.enable", () -> selected.accept(
                p -> run("plans.guide.enable", baselines.enable(p.get(0), p.get(1), true), reload))));
        out.add(writing("plans.guide.disable", () -> selected.accept(
                p -> run("plans.guide.disable", baselines.enable(p.get(0), p.get(1), false), reload))));
        out.add(button("plans.verifyNew", () -> selected.accept(
                p -> openInEditor.accept(baselines.verifyScript(p.get(0), p.get(1)) + "\n"))));
        out.add(writing("plans.accept", () -> selected.accept(
                p -> run("plans.accept", baselines.accept(p.get(0), p.get(1)), reload))));
        out.add(writing("plans.guide.drop", () -> selected.accept(
                p -> run("plans.guide.drop", baselines.drop(p.get(0), p.get(1)), reload))));
        out.add(writing("plans.export", () -> selected.accept(p -> transfer("plans.export",
                (owner, table) -> baselines.export(owner, table, p.get(0)), reload))));
        out.add(writing("plans.load", () -> transfer("plans.load", baselines::load, reload)));
        return out;
    }

    Tab cursorsTab() {
        search.setPromptText(I18n.t("plans.search"));
        search.setOnAction(e -> loadCursors());
        Button capture = writing("plans.force", () -> selected(cursors,
                r -> run("plans.run.force", baselines.capture(r.get(0), r.get(1), true), this::loadCursors)));
        Button apply = writing("plans.applyTo", () -> selected(cursors, this::applyTo));
        return tab("plans.tab.cursors", cursors, button("tools.refresh", this::loadCursors), search, capture, apply,
                button("object.openInEditor", () -> selected(cursors, r -> openInEditor.accept(r.get(4) + "\n"))));
    }

    Tab outlinesTab() {
        return tab("plans.tab.outlines", outlines, button("tools.refresh", this::loadOutlines));
    }

    Tab advisorsTab() {
        CheckBox declared = new CheckBox(I18n.t("advisor.structure.haveLicense"));
        FlowPane gated = new FlowPane(8, 8, button("tools.refresh", this::loadProfiles),
                button("plans.tuning", () -> selected(cursors,
                        r -> openInEditor.accept(baselines.tuningScript(r.get(0)) + "\n"))),
                button("plans.access", () -> selected(cursors,
                        r -> openInEditor.accept(baselines.accessScript(r.get(4)) + "\n"))),
                writing("plans.profile.drop", () -> selected(profiles,
                        r -> run("plans.profile.drop", baselines.dropProfile(r.get(0)), this::loadProfiles))));
        boolean forbidden = app.policy().forbidLicensedDiagnostics();
        Label note = new Label(I18n.t(forbidden ? "perf.license.forbidden" : "plans.advisors.note"));
        note.setWrapText(true);
        declared.setWrapText(true);
        declared.setDisable(true);
        gated.setDisable(true);
        profiles.setDisable(true);
        if (!forbidden) {
            Fx.on(app.inBackground(() -> licence.allowed(profile.id(), false)), on -> {
                declared.setSelected(on);
                declared.setDisable(false);
                gated.setDisable(!on);
                profiles.setDisable(!on);
            }, e -> status.setText(Fx.message(e)));
        }
        declared.setOnAction(e -> {
            boolean on = declared.isSelected();
            gated.setDisable(!on);
            profiles.setDisable(!on);
            profiles.getItems().clear();
            Fx.on(app.inBackground(() -> {
                licence.set(profile.id(), on);
                return on;
            }), x -> {}, error -> status.setText(Fx.message(error)));
        });
        VBox box = new VBox(8, note, declared, gated, profiles);
        box.setPadding(new Insets(8, 0, 0, 0));
        VBox.setVgrow(profiles, Priority.ALWAYS);
        return new Tab(I18n.t("plans.tab.advisors"), box);
    }

    void loadCursors() {
        fill(baselines.cursorsSql(search.getText()), cursors);
    }

    void loadOutlines() {
        fill(baselines.outlinesSql(), outlines);
    }

    /** Legge i profili: si chiama solo dai pulsanti che la dichiarazione accende. */
    private void loadProfiles() {
        fill(baselines.profilesSql(), profiles);
    }

    private void applyTo(List<String> cursor) {
        TextArea original = A11y.name(new TextArea(), I18n.t("plans.applyTo.original"));
        original.setPromptText(I18n.t("plans.applyTo.original"));
        original.setPrefRowCount(6);
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("plans.applyTo"),
                I18n.t("plans.applyTo.original"), original,
                () -> baselines.applyTo(cursor.get(0), cursor.get(1), original.getText()),
                List.of(original.textProperty())), openInEditor, this::loadCursors);
    }

    private interface Transfer {
        List<AdminStatement> statements(String owner, String table);
    }

    private void transfer(String titleKey, Transfer transfer, Runnable done) {
        TextField owner = A11y.name(new TextField(), I18n.t("plans.transfer.owner"));
        owner.setPromptText(I18n.t("plans.transfer.owner"));
        TextField table = A11y.name(new TextField(), I18n.t("plans.transfer.table"));
        table.setPromptText(I18n.t("plans.transfer.table"));
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t(titleKey),
                I18n.t("plans.transfer.note"), new VBox(6, owner, table), () -> {
                    if (owner.getText().isBlank() || table.getText().isBlank()) {
                        throw new IllegalArgumentException(I18n.t("plans.transfer.note"));
                    }
                    return transfer.statements(owner.getText(), table.getText());
                }, List.of(owner.textProperty(), table.textProperty())), openInEditor, done);
    }

    private void run(String titleKey, List<AdminStatement> statements, Runnable done) {
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t(titleKey), "", null, () -> statements,
                List.of()), openInEditor, done);
    }

    private void fill(String sql, TableView<List<String>> target) {
        CompletableFuture<TextRows> rows = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql, 500);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(rows, r -> {
            target.getItems().setAll(r.rows());
            status.setText(I18n.t("admin.view.count", r.rows().size()));
        }, e -> {
            target.getItems().clear();
            status.setText(Fx.message(e));
        });
    }

    private void selected(TableView<List<String>> table, Consumer<List<String>> action) {
        List<String> row = table.getSelectionModel().getSelectedItem();
        if (row == null) {
            status.setText(I18n.t("plans.select"));
        } else {
            action.accept(row);
        }
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private Button writing(String key, Runnable action) {
        Button b = button(key, action);
        b.setDisable(profile.readOnly());
        return b;
    }

    private static Tab tab(String key, TableView<?> table, javafx.scene.Node... bar) {
        VBox box = new VBox(8, new FlowPane(8, 8, bar), table);
        box.setPadding(new Insets(8, 0, 0, 0));
        VBox.setVgrow(table, Priority.ALWAYS);
        return new Tab(I18n.t(key), box);
    }

    private static TableView<List<String>> table(String nameKey, String... columns) {
        TableView<List<String>> t = A11y.name(new TableView<>(), I18n.t(nameKey));
        for (int i = 0; i < columns.length; i++) {
            int index = i;
            TableColumn<List<String>, String> c = new TableColumn<>(I18n.t(columns[i]));
            c.setCellValueFactory(d -> new ReadOnlyStringWrapper(
                    index < d.getValue().size() && d.getValue().get(index) != null
                            ? SlowQueriesPane.preview(d.getValue().get(index)) : ""));
            c.setPrefWidth(i == columns.length - 1 ? 360 : 130);
            t.getColumns().add(c);
        }
        return t;
    }
}
