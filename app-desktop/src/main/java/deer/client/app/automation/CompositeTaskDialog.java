package deer.client.app.automation;

import deer.client.analysis.composite.CompositeProblem;
import deer.client.analysis.composite.CompositeTask;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import deer.client.analysis.send.SendDestination;
import deer.client.analysis.send.SendStore;
import deer.client.connections.ConnectionGroups;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * Crea o modifica un'attività composta: un nome e i passi in ordine, ognuno
 * con la scelta «continua se fallisce» o «ferma tutto».
 */
final class CompositeTaskDialog {
    private CompositeTaskDialog() {}

    /**
     * Il dialogo.
     *
     * @param task quella da modificare, o {@code null}
     * @param savedTasks le attività salvate, per i passi export e copia
     * @param composites i nomi delle attività composte che ci sono già
     */
    static Optional<CompositeTask> edit(AppContext app, CompositeTask task, List<String> savedTasks,
            List<String> composites) {
        Dialog<CompositeTask> dialog = new Dialog<>();
        dialog.setTitle(I18n.t(task == null ? "comp.new" : "comp.edit"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        ButtonType ok = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        AnalysisStyles.apply(dialog.getDialogPane());
        TextField name = A11y.name(new TextField(task == null ? "" : task.name()), I18n.t("comp.name"));
        ObservableList<CompositeTask.Step> steps = FXCollections.observableArrayList(
                task == null ? List.of() : task.steps());
        ListView<CompositeTask.Step> list = A11y.name(new ListView<>(steps), I18n.t("comp.steps"));
        list.setPrefHeight(220);
        list.setPlaceholder(new Label(I18n.t("comp.noSteps")));
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(CompositeTask.Step s, boolean empty) {
                super.updateItem(s, empty);
                setText(empty || s == null ? null : (getIndex() + 1) + ". " + AutomationTexts.step(s) + " · "
                        + I18n.t(s.continueOnFailure() ? "comp.continue" : "comp.stop"));
            }
        });
        Button add = new Button(I18n.t("an.add"));
        add.setOnAction(e -> step(app, null, savedTasks).ifPresent(steps::add));
        Button edit = new Button(I18n.t("an.edit"));
        edit.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                step(app, steps.get(i), savedTasks).ifPresent(s -> steps.set(i, s));
            }
        });
        Button remove = new Button(I18n.t("an.delete"));
        remove.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                steps.remove(i);
            }
        });
        Button dry = new Button(I18n.t("comp.dryRun"));
        dry.setOnAction(e -> DryRun.show(app, new CompositeTask(name.getText().strip(), List.copyOf(steps))));
        Button up = new Button(I18n.t("an.up"));
        up.setOnAction(e -> move(list, steps, -1));
        Button down = new Button(I18n.t("an.down"));
        down.setOnAction(e -> move(list, steps, 1));
        for (Button b : List.of(edit, remove, up, down)) {
            b.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        }
        Label problem = new Label();
        problem.getStyleClass().add("tile-error");
        VBox box = new VBox(8, deer.client.app.automation.AnalysisStyles.label(I18n.t("comp.name"), name), name,
                new Label(I18n.t("comp.steps")), list, new HBox(6, add, edit, remove, up, down, dry), problem);
        box.setPadding(new Insets(10));
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().setPrefWidth(640);
        dialog.getDialogPane().lookupButton(ok).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            if (name.getText().isBlank()) {
                problem.setText(I18n.t("comp.needName"));
                e.consume();
            } else if (steps.isEmpty()) {
                problem.setText(I18n.t("comp.needSteps"));
                e.consume();
            } else {
                String wanted = name.getText().strip();
                if ((task == null || !wanted.equals(task.name())) && composites.contains(wanted)) {
                    problem.setText(ExplanationTexts.text(Explanation.of(CompositeProblem.NAME_TAKEN, wanted)));
                    e.consume();
                }
            }
        });
        dialog.setResultConverter(b -> b == ok ? new CompositeTask(name.getText().strip(), List.copyOf(steps)) : null);
        return dialog.showAndWait();
    }

    private static void move(ListView<CompositeTask.Step> list, ObservableList<CompositeTask.Step> steps, int by) {
        int i = list.getSelectionModel().getSelectedIndex();
        int j = i + by;
        if (i < 0 || j < 0 || j >= steps.size()) {
            return;
        }
        CompositeTask.Step s = steps.remove(i);
        steps.add(j, s);
        list.getSelectionModel().clearAndSelect(j);
    }

    /** Il dialogo di un passo. */
    static Optional<CompositeTask.Step> step(AppContext app, CompositeTask.Step step, List<String> savedTasks) {
        Dialog<CompositeTask.Step> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("comp.step"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        ButtonType ok = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        AnalysisStyles.apply(dialog.getDialogPane());
        ComboBox<CompositeTask.Kind> kind = A11y.name(new ComboBox<>(), I18n.t("comp.kind"));
        kind.getItems().setAll(CompositeTask.Kind.values());
        kind.setValue(step == null ? CompositeTask.Kind.SCRIPT : step.kind());
        kind.setConverter(converter(CompositeTaskDialog::kindName));
        ComboBox<String> saved = A11y.name(new ComboBox<>(), I18n.t("comp.savedTask"));
        saved.getItems().setAll(savedTasks);
        saved.setValue(step == null || !savedTasks.contains(step.taskName()) ? null : step.taskName());
        ComboBox<Target> connection = A11y.name(new ComboBox<>(), I18n.t("dash.tile.connection"));
        connection.getItems().add(new Target("", "—"));
        app.sqlConnections().forEach(p -> connection.getItems().add(new Target(p.id(), p.name())));
        if (step != null) {
            connection.getItems().stream().filter(c -> c.id().equals(step.connectionId())).findFirst()
                    .ifPresentOrElse(connection::setValue, () -> {
                        if (!step.connectionId().isEmpty()) {
                            Target kept = new Target(step.connectionId(), step.connectionId());
                            connection.getItems().add(kept);
                            connection.setValue(kept);
                        }
                    });
        }
        // La destinazione dei confronti: sempre una connessione sola.
        ComboBox<Target> other = A11y.name(new ComboBox<>(), I18n.t("comp.other"));
        app.sqlConnections().forEach(p -> other.getItems().add(new Target(p.id(), p.name())));
        if (step != null) {
            other.getItems().stream().filter(c -> c.id().equals(step.taskName())).findFirst()
                    .ifPresent(other::setValue);
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                var config = app.platform().directories().config();
                return new Choices(new ConnectionGroups(config).all(), new SendStore(config).all());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, app.background()), found -> found.groups().forEach(g -> {
            Target group = new Target("group:" + g.name(), I18n.t("comp.group", g.name()));
            if (connection.getItems().stream().noneMatch(c -> c.id().equals(group.id()))) {
                connection.getItems().add(group);
            } else if (connection.getValue() != null && connection.getValue().id().equals(group.id())) {
                connection.getItems().replaceAll(c -> c.id().equals(group.id()) ? group : c);
                connection.setValue(group);
            }
        }), e -> Fx.error(I18n.t("comp.step"), e));
        TextField target = A11y.name(new TextField(step == null ? "" : step.taskName()), I18n.t("comp.target"));
        target.setPromptText(I18n.t("comp.target.prompt"));
        TextField condition = A11y.name(new TextField(step == null ? "" : step.condition()), I18n.t("comp.condition"));
        condition.setPromptText("ok · failed · exists C:\\file · ${n} > 0");
        TextField forEach = A11y.name(new TextField(step == null ? "" : step.forEach()), I18n.t("comp.forEach"));
        forEach.setPromptText("values a,b · files C:\\dir\\*.csv · rows SELECT … · group X");
        Button destinations = new Button(I18n.t("send.manage"));
        destinations.setOnAction(e -> SendDestinationsDialog.show(app));
        TextField file = A11y.name(new TextField(step == null ? "" : step.file()), I18n.t("comp.file"));
        TextArea sql = A11y.name(new TextArea(step == null ? "" : step.sql()), I18n.t("comp.sql"));
        sql.setPrefRowCount(4);
        Spinner<Integer> seconds = A11y.name(new Spinner<>(1, 86_400, step == null || step.seconds() == 0 ? 10
                : step.seconds()), I18n.t("comp.seconds"));
        seconds.setEditable(true);
        CheckBox go = new CheckBox(I18n.t("comp.continueOnFailure"));
        go.setSelected(step != null && step.continueOnFailure());
        Runnable update = () -> {
            CompositeTask.Kind k = kind.getValue();
            boolean usesSaved = k == CompositeTask.Kind.EXPORT || k == CompositeTask.Kind.TRANSFER;
            saved.setDisable(!usesSaved);
            connection.setDisable(!Set.of(CompositeTask.Kind.SCRIPT, CompositeTask.Kind.QUERY_EXPORT,
                    CompositeTask.Kind.IMPORT, CompositeTask.Kind.SET, CompositeTask.Kind.SCHEMA_COMPARE,
                    CompositeTask.Kind.DATA_COMPARE, CompositeTask.Kind.DOCUMENT, CompositeTask.Kind.HEALTH,
                    CompositeTask.Kind.ANALYZE, CompositeTask.Kind.REPORT).contains(k));
            other.setDisable(!Set.of(CompositeTask.Kind.SCHEMA_COMPARE, CompositeTask.Kind.DATA_COMPARE)
                    .contains(k));
            sql.setPromptText(other.isDisabled() ? k == CompositeTask.Kind.DOCUMENT ? I18n.t("comp.schema.prompt")
                    : "" : I18n.t("comp.compare.prompt"));
            file.setDisable(usesSaved || k == CompositeTask.Kind.WAIT || k == CompositeTask.Kind.SET);
            sql.setDisable(!Set.of(CompositeTask.Kind.QUERY_EXPORT, CompositeTask.Kind.SET,
                    CompositeTask.Kind.PROGRAM, CompositeTask.Kind.SEND, CompositeTask.Kind.REPORT, CompositeTask.Kind.SCHEMA_COMPARE,
                    CompositeTask.Kind.DATA_COMPARE, CompositeTask.Kind.DOCUMENT).contains(k));
            target.setDisable(!Set.of(CompositeTask.Kind.SET, CompositeTask.Kind.IMPORT, CompositeTask.Kind.ZIP,
                    CompositeTask.Kind.SEND, CompositeTask.Kind.REPORT, CompositeTask.Kind.ANALYZE).contains(k));
            condition.setDisable(k == CompositeTask.Kind.WAIT);
            forEach.setDisable(k == CompositeTask.Kind.WAIT);
            go.setDisable(k == CompositeTask.Kind.WAIT);
        };
        kind.valueProperty().addListener((o, a, b) -> update.run());
        update.run();
        Label problem = new Label();
        problem.getStyleClass().add("tile-error");
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.setPadding(new Insets(10));
        int r = 0;
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("comp.kind"), kind), kind);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("comp.savedTask"), saved), saved);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.connection"), connection), connection);
        g.addRow(r++, AnalysisStyles.label(I18n.t("comp.other"), other), other);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("comp.file"), file), file);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("comp.sql"), sql), sql);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("comp.seconds"), seconds), seconds);
        g.addRow(r++, AnalysisStyles.label(I18n.t("comp.target"), target), target);
        g.addRow(r++, AnalysisStyles.label(I18n.t("comp.condition"), condition), condition);
        g.addRow(r++, AnalysisStyles.label(I18n.t("comp.forEach"), forEach), forEach);
        g.addRow(r++, new Label(), go);
        g.addRow(r++, new Label(), destinations);
        g.add(problem, 0, r, 2, 1);
        GridPane.setHgrow(file, Priority.ALWAYS);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().setPrefWidth(600);
        dialog.getDialogPane().lookupButton(ok).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            boolean noConnection = connection.getValue() == null || connection.getValue().id().isEmpty();
            String p = switch (kind.getValue()) {
                case EXPORT, TRANSFER -> saved.getValue() == null ? I18n.t("comp.needSaved") : null;
                case SCRIPT -> noConnection || file.getText().isBlank() ? I18n.t("comp.needConnectionFile") : null;
                case QUERY_EXPORT -> {
                    if (noConnection || file.getText().isBlank() || sql.getText().isBlank()) {
                        yield I18n.t("comp.needQuery");
                    }
                    try {
                        TaskEngine.queryExportPath(file.getText().strip());
                        yield null;
                    } catch (IOException ex) {
                        yield Fx.message(ex);
                    }
                }
                case SET -> target.getText().isBlank() || sql.getText().isBlank() ? I18n.t("comp.needFields") : null;
                case IMPORT -> noConnection || file.getText().isBlank() || target.getText().isBlank()
                        ? I18n.t("comp.needFields") : null;
                case PROGRAM -> file.getText().isBlank() ? I18n.t("comp.needFields") : null;
                case ZIP, SEND -> file.getText().isBlank() || target.getText().isBlank()
                        ? I18n.t("comp.needFields") : null;
                case REPORT -> noConnection || file.getText().isBlank() || target.getText().isBlank()
                        ? I18n.t("comp.needFields") : null;
                case WAIT -> null;
                case SCHEMA_COMPARE, DATA_COMPARE -> noConnection || other.getValue() == null
                        || file.getText().isBlank() ? I18n.t("comp.needFields") : null;
                case DOCUMENT, HEALTH -> noConnection || file.getText().isBlank() ? I18n.t("comp.needFields") : null;
                case ANALYZE -> noConnection || file.getText().isBlank() || target.getText().isBlank()
                        ? I18n.t("comp.needFields") : null;
            };
            if (p != null) {
                problem.setText(p);
                e.consume();
            }
        });
        dialog.setResultConverter(b -> {
            if (b != ok) {
                return null;
            }
            String conn = connection.getValue() == null ? "" : connection.getValue().id();
            CompositeTask.Kind k = kind.getValue();
            CompositeTask.Step made = switch (k) {
                case SCRIPT -> CompositeTask.Step.script(conn, file.getText().strip(), go.isSelected());
                case EXPORT -> CompositeTask.Step.export(saved.getValue(), go.isSelected());
                case QUERY_EXPORT -> CompositeTask.Step.queryExport(conn, sql.getText().strip(),
                        file.getText().strip(), go.isSelected());
                case TRANSFER -> CompositeTask.Step.transfer(saved.getValue(), go.isSelected());
                case WAIT -> CompositeTask.Step.waitFor(seconds.getValue());
                case SET, IMPORT -> new CompositeTask.Step(k, target.getText().strip(), conn,
                        k == CompositeTask.Kind.SET ? "" : file.getText().strip(),
                        k == CompositeTask.Kind.SET ? sql.getText().strip() : "", "", 0, go.isSelected());
                case REPORT -> new CompositeTask.Step(k, target.getText().strip(), conn, file.getText().strip(),
                        sql.getText().strip(), "", 0, go.isSelected());
                case PROGRAM, ZIP, SEND -> new CompositeTask.Step(k,
                        k == CompositeTask.Kind.PROGRAM ? "" : target.getText().strip(), "", file.getText().strip(),
                        k == CompositeTask.Kind.ZIP ? "" : sql.getText().strip(), "", 0, go.isSelected());
                case SCHEMA_COMPARE, DATA_COMPARE -> new CompositeTask.Step(k, other.getValue().id(), conn,
                        file.getText().strip(), sql.getText(), "", 0, go.isSelected());
                case DOCUMENT, HEALTH -> new CompositeTask.Step(k, "", conn, file.getText().strip(),
                        k == CompositeTask.Kind.DOCUMENT ? sql.getText().strip() : "", "", 0, go.isSelected());
                case ANALYZE -> new CompositeTask.Step(k, target.getText().strip(), conn, file.getText().strip(), "",
                        "", 0, go.isSelected());
            };
            return k == CompositeTask.Kind.WAIT ? made
                    : made.withFlow(condition.getText().strip(), forEach.getText().strip());
        });
        return dialog.showAndWait();
    }

    private record Target(String id, String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    private record Choices(List<ConnectionGroups.Group> groups, List<SendDestination> destinations) {}

    static String kindName(CompositeTask.Kind k) {
        return switch (k) {
            case SCRIPT -> I18n.t("comp.kind.script");
            case EXPORT -> I18n.t("comp.kind.export");
            case QUERY_EXPORT -> I18n.t("comp.kind.queryExport");
            case TRANSFER -> I18n.t("comp.kind.transfer");
            case WAIT -> I18n.t("comp.kind.wait");
            case SET -> I18n.t("comp.kind.set");
            case IMPORT -> I18n.t("comp.kind.import");
            case PROGRAM -> I18n.t("comp.kind.program");
            case ZIP -> I18n.t("comp.kind.zip");
            case SEND -> I18n.t("comp.kind.send");
            case REPORT -> I18n.t("comp.kind.report");
            case SCHEMA_COMPARE -> I18n.t("comp.kind.schemaCompare");
            case DATA_COMPARE -> I18n.t("comp.kind.dataCompare");
            case DOCUMENT -> I18n.t("comp.kind.document");
            case HEALTH -> I18n.t("comp.kind.health");
            case ANALYZE -> I18n.t("comp.kind.analyze");
        };
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> fn) {
        return new StringConverter<>() {
            @Override
            public String toString(T t) {
                return t == null ? "" : fn.apply(t);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }
}
