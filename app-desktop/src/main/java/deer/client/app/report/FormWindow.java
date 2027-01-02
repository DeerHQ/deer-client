package deer.client.app.report;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptBinds;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.CallableStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.Chart;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Il modo di solo uso: campi, griglia, grafico e pulsanti, senza editor né disegno. Non è un confine di
 * sicurezza: i limiti veri sono i permessi sul database. Aprire non esegue nulla.
 */
final class FormWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ReportDefinition definition;
    private final Path folder;
    private final SqlFlavor flavor;
    private final FormInputs inputs;
    private final TableView<List<String>> table = new TableView<>();
    private final VBox chart = new VBox();
    private final Label status = new Label();
    private final Button export = new Button(I18n.t("report.export"));
    private final FlowPane buttons = new FlowPane(8, 6);
    private ReportData.Part shown;
    private Map<String, String> shownValues = Map.of();

    private FormWindow(AppContext app, ConnectionProfile profile, ReportDefinition definition, Path folder,
            SqlFlavor flavor) {
        this.app = app;
        this.profile = profile;
        this.definition = definition;
        this.folder = folder;
        this.flavor = flavor;
        this.inputs = new FormInputs(definition, definition.parameterNames(flavor), (sql, combo) ->
                Fx.on(connected(s -> new ReportRunner(s, profile, flavor).query(sql, Map.of())),
                        r -> combo.getItems().setAll(r.rows().stream().map(row -> row.getFirst()).toList()),
                        this::failed));
    }

    static void show(AppContext app, ConnectionProfile profile, ReportDefinition definition, Path file,
            SqlFlavor flavor) {
        new FormWindow(app, profile, definition, file.toAbsolutePath().getParent(), flavor).open();
    }

    private <T> CompletableFuture<T> connected(java.util.function.Function<DatabaseSession,
            CompletableFuture<T>> work) {
        return app.sessions().connect(profile).thenCompose(work);
    }

    private void open() {
        Button run = new Button(I18n.t("report.run"));
        run.setDefaultButton(true);
        run.setOnAction(e -> read(definition.query()));
        run.setDisable(definition.query().isEmpty());
        buttons.getChildren().add(run);
        for (ReportDefinition.Action action : definition.actions()) {
            Button button = new Button(action.label());
            button.setMnemonicParsing(false);
            button.setOnAction(e -> act(action));
            buttons.getChildren().add(button);
        }
        export.setDisable(true);
        export.setOnAction(e -> save(new ArrayList<>(List.of(shown)), shownValues));
        buttons.getChildren().add(export);
        table.setAccessibleText(definition.title());
        Label connection = new Label(I18n.t("report.connection", profile.name()));
        Label limits = new Label(I18n.t("form.limits"));
        limits.setWrapText(true);
        VBox root = new VBox(10, deer.client.app.admin.ProtectedRead.badge(() -> new ConnectionProfile[] {profile}), connection, inputs.pane, buttons, chart, table, status, limits);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = new Stage();
        Scene scene = new Scene(root, 760, 560);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.setTitle(definition.title());
        HelpContext.tag(stage, HelpTopic.SAVED_TASKS);
        stage.show();
    }

    private boolean valid() {
        var problem = inputs.problem();
        status.setText(problem.orElse(""));
        return problem.isEmpty();
    }

    private void busy(boolean on) {
        buttons.setDisable(on);
        status.setText(on ? I18n.t("report.running") : "");
    }

    private void failed(Throwable e) {
        busy(false);
        Fx.error(definition.title(), I18n.t("form.failed", Fx.message(e)));
    }

    private void read(String sql) {
        if (!valid()) {
            return;
        }
        Map<String, String> values = inputs.values();
        busy(true);
        Fx.on(connected(s -> new ReportRunner(s, profile, flavor).query(sql, values)), result -> {
            busy(false);
            boolean main = sql.equals(definition.query());
            shown = ReportData.part("", result.columns(), result.rows(), List.of(), List.of(), "",
                    main ? definition.highlights() : List.of(), main ? definition.chart() : null, false, false);
            shownValues = values;
            table.getColumns().clear();
            for (int i = 0; i < result.columns().size(); i++) {
                int at = i;
                TableColumn<List<String>, String> column = new TableColumn<>(result.columns().get(i));
                column.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().get(at)));
                table.getColumns().add(column);
            }
            table.setItems(FXCollections.observableArrayList(result.rows()));
            chart.getChildren().clear();
            if (shown.chart() != null) {
                chart.getChildren().add(chart(shown.chart()));
            }
            export.setDisable(false);
        }, this::failed);
    }

    private static Chart chart(ReportData.Series series) {
        Chart out;
        if ("pie".equals(series.type())) {
            PieChart pie = new PieChart();
            series.points().forEach((k, v) -> pie.getData().add(new PieChart.Data(k, v.doubleValue())));
            out = pie;
        } else {
            XYChart<String, Number> xy = "line".equals(series.type())
                    ? new LineChart<>(new CategoryAxis(), new NumberAxis())
                    : new BarChart<>(new CategoryAxis(), new NumberAxis());
            XYChart.Series<String, Number> data = new XYChart.Series<>();
            data.setName(series.title());
            series.points().forEach((k, v) -> data.getData().add(new XYChart.Data<>(k, v)));
            xy.getData().add(data);
            out = xy;
        }
        out.setAnimated(false);
        out.setPrefHeight(220);
        out.setAccessibleText(series.title() + " " + series.points());
        return out;
    }

    private void act(ReportDefinition.Action action) {
        switch (action.kind()) {
            case "QUERY" -> read(action.sql());
            case "EXPORT" -> export(action.sql().isEmpty() ? definition.query() : action.sql());
            case "WRITE" -> write(action);
            case "SCRIPT" -> script(action);
            case "TASK" -> task(action);
            default -> status.setText(I18n.t("form.unknownAction", action.kind()));
        }
    }

    private void export(String sql) {
        if (!valid()) {
            return;
        }
        Map<String, String> values = inputs.values();
        busy(true);
        Fx.on(connected(s -> new ReportRunner(s, profile, flavor).query(sql, values)), r -> {
            busy(false);
            save(List.of(ReportData.part("", r.columns(), r.rows(), List.of(), List.of(), "",
                    definition.highlights(), null, false, false)), values);
        }, this::failed);
    }

    private void save(List<ReportData.Part> parts, Map<String, String> values) {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF, HTML, Excel", "*.pdf", "*.html",
                "*.xlsx"));
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, table.getScene().getWindow());
        if (file == null) {
            return;
        }
        var texts = ReportOutput.texts(definition, values);
        String page = I18n.t("print.page");
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                ReportOutput.write(file.toPath(), texts, parts, page);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), done -> status.setText(I18n.t("print.saved", file.getName())), this::failed);
    }

    private String target() {
        return profile.name() + " (" + profile.environment() + ")";
    }

    /** Un'azione che scrive: si mostra tutto, si conferma, poi va su una connessione sua. */
    private void write(ReportDefinition.Action action) {
        if (!valid()) {
            return;
        }
        Map<String, String> values = inputs.values();
        ReportDefinition.Statement statement = ReportDefinition.bind(action.sql(), values, flavor);
        StringBuilder parameters = new StringBuilder();
        values.forEach((k, v) -> {
            if (action.sql().contains(k)) {
                parameters.append('\n').append(k).append(" = ").append(v.isEmpty() ? "NULL" : v);
            }
        });
        if (!Fx.confirm(action.label(), I18n.t("form.confirmWrite", target(), action.sql(), parameters))) {
            return;
        }
        ScriptBinds binds = new ScriptBinds() {
            @Override
            public String sql() {
                return statement.sql();
            }

            @Override
            public void set(CallableStatement st) throws SQLException {
                for (int i = 0; i < statement.values().size(); i++) {
                    st.setObject(i + 1, statement.values().get(i));
                }
            }

            @Override
            public void read(CallableStatement st) {
                // Nessuna uscita.
            }
        };
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
        busy(true);
        Fx.on(app.sessions().connectTask(profile).thenCompose(session -> session
                .executeBound(statement.sql(), options, binds)
                .thenCompose(r -> session.isAutoCommit() ? CompletableFuture.completedFuture(null) : session.commit())
                .handle((done, e) -> {
                    CompletableFuture<Void> end = e == null || session.isAutoCommit()
                            ? CompletableFuture.completedFuture(null) : session.rollback();
                    return end.handle((x, ignored) -> {
                        Fx.later(() -> app.sessions().releaseTask(session));
                        if (e != null) {
                            throw new CompletionException(e);
                        }
                        return x;
                    });
                }).thenCompose(f -> f)), done -> {
                    busy(false);
                    status.setText(I18n.t("form.done"));
                }, this::failed);
    }

    private void script(ReportDefinition.Action action) {
        Path file = folder.resolve(action.target());
        busy(true);
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return Files.readString(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), text -> {
            busy(false);
            String start = text.length() > 2000 ? text.substring(0, 2000) + "…" : text;
            if (!Fx.confirm(action.label(), I18n.t("form.confirmWrite", target(), start, ""))) {
                return;
            }
            busy(true);
            Fx.on(CompletableFuture.supplyAsync(() -> {
                try {
                    return Automation.of(app).runScript(profile, text, true, line -> { });
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, app.background()), result -> {
                busy(false);
                status.setText(result.failed() > 0 ? I18n.t("task.statementsFailed", String.valueOf(result.failed()))
                        : I18n.t("form.done"));
            }, this::failed);
        }, this::failed);
    }

    private void task(ReportDefinition.Action action) {
        if (!Fx.confirm(action.label(), I18n.t("form.confirmTask", action.target()))) {
            return;
        }
        Automation automation = Automation.of(app);
        busy(true);
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return automation.runSavedNamed(action.target());
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, app.background()), result -> {
            busy(false);
            status.setText(result);
        }, this::failed);
    }
}
