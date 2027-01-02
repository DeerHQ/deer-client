package deer.client.app.report;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.print.PrintOptions;
import deer.client.app.print.PrintPages;
import deer.client.app.privacy.Masking;
import deer.client.app.shell.FileDialogs;
import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.core.ConnectionProfile;
import deer.client.sql.SqlFlavor;
import deer.client.engine.MetadataService;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Report e moduli di sola lettura: si salvano dalla query dell'editor e si
 * eseguono sulla connessione di chi li apre. Aprirli non esegue nulla.
 */
public final class ReportActions {
    private static final int MAX_ROWS = 10_000;

    private ReportActions() {}

    /** Salva la query come definizione di report o di modulo. */
    public static void create(String query) {
        if (query.isBlank()) {
            Fx.info(I18n.t("report.title"), I18n.t("report.noQuery"));
            return;
        }
        Optional<String> groups = ask(I18n.t("report.groups"), "");
        if (groups.isEmpty()) {
            return;
        }
        Optional<String> totals = ask(I18n.t("report.totals"), "");
        if (totals.isEmpty()) {
            return;
        }
        File file = choose(true, "JSON", "*.json");
        if (file == null) {
            return;
        }
        String title = file.getName().replaceFirst("(\\.report)?\\.json$", "");
        ReportDefinition definition = new ReportDefinition(title, query, list(groups.get()), list(totals.get()));
        CompletableFuture.runAsync(() -> {
            try {
                definition.write(file.toPath());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).whenComplete((done, e) -> {
            if (e != null) {
                Fx.later(() -> Fx.error(I18n.t("report.title"), e));
            }
        });
    }

    /** Chiede i parametri e scrive il report in PDF o HTML. */
    public static void run(AppContext app, ConnectionProfile profile) {
        open(app, profile, definition -> {
            SqlFlavor flavor = flavor(app, profile);
            Map<String, String> values = new LinkedHashMap<>();
            for (String name : definition.parameterNames(flavor)) {
                Optional<String> value = ask(name, "");
                if (value.isEmpty()) {
                    return;
                }
                values.put(name, value.get());
            }
            File file = choose(true, "PDF, HTML", "*.pdf", "*.html");
            if (file == null) {
                return;
            }
            String total = I18n.t("report.total");
            String page = I18n.t("print.page");
            Fx.on(read(app, profile, definition, values).thenApplyAsync(bound -> {
                List<String> columns = bound.rows().columns();
                List<List<String>> rows = ReportLayout.rows(columns, masked(profile, bound), definition.groups(),
                        definition.totals(), total);
                try {
                    Path target = file.toPath();
                    if (file.getName().endsWith(".html")) {
                        Files.writeString(target, ReportLayout.html(definition.title(), columns, rows));
                    } else {
                        Files.write(target, PrintPages.table(columns,
                                rows.stream().map(r -> r.stream().map(String::valueOf).toList()).toList(),
                                definition.title(), page, PrintOptions.DEFAULT));
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return bound.rows().rows().size();
            }, app.background()), count -> Fx.info(I18n.t("report.title"), I18n.t("report.done", count)),
                    e -> Fx.error(I18n.t("report.title"), e));
        });
    }

    /** La finestra di solo uso: campi per i parametri, griglia ed esportazione in HTML. */
    public static void form(AppContext app, ConnectionProfile profile) {
        open(app, profile, definition -> {
            GridPane fields = new GridPane();
            fields.setHgap(8);
            fields.setVgap(6);
            Map<String, TextField> inputs = new LinkedHashMap<>();
            for (String name : definition.parameterNames(flavor(app, profile))) {
                TextField input = new TextField();
                Label label = new Label(name);
                label.setLabelFor(input);
                fields.addRow(inputs.size(), label, input);
                inputs.put(name, input);
            }
            TableView<List<String>> table = new TableView<>();
            table.setAccessibleText(definition.title());
            AtomicReference<String> html = new AtomicReference<>();
            Button export = new Button(I18n.t("report.export"));
            export.setDisable(true);
            Button run = new Button(I18n.t("report.run"));
            run.setDefaultButton(true);
            run.setOnAction(e -> {
                Map<String, String> values = new LinkedHashMap<>();
                inputs.forEach((name, input) -> values.put(name, input.getText()));
                run.setDisable(true);
                Fx.on(read(app, profile, definition, values), bound -> {
                    List<String> columns = bound.rows().columns();
                    List<List<String>> rows = masked(profile, bound);
                    table.getColumns().clear();
                    for (int i = 0; i < columns.size(); i++) {
                        int at = i;
                        TableColumn<List<String>, String> column = new TableColumn<>(columns.get(i));
                        column.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().get(at)));
                        table.getColumns().add(column);
                    }
                    table.setItems(FXCollections.observableArrayList(rows));
                    html.set(ReportLayout.html(definition.title(), columns, rows));
                    export.setDisable(false);
                    run.setDisable(false);
                }, x -> {
                    run.setDisable(false);
                    Fx.error(definition.title(), x);
                });
            });
            export.setOnAction(e -> {
                File file = choose(true, "HTML", "*.html");
                if (file != null) {
                    String content = html.get();
                    CompletableFuture.runAsync(() -> {
                        try {
                            Files.writeString(file.toPath(), content);
                        } catch (IOException x) {
                            throw new UncheckedIOException(x);
                        }
                    }, app.background()).whenComplete((done, x) -> {
                        if (x != null) {
                            Fx.later(() -> Fx.error(definition.title(), x));
                        }
                    });
                }
            });
            Label connection = new Label(I18n.t("report.connection", profile.name()));
            VBox root = new VBox(10, connection, fields, new HBox(8, run, export), table);
            VBox.setVgrow(table, Priority.ALWAYS);
            root.setPadding(new Insets(12));
            Stage stage = new Stage();
            Scene scene = new Scene(root, 720, 480);
            if (Fx.mainWindow() != null) {
                scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
                stage.initOwner(Fx.mainWindow());
            }
            stage.setScene(scene);
            stage.setTitle(definition.title());
            HelpContext.tag(stage, HelpTopic.SAVED_TASKS);
            stage.show();
        });
    }

    private static void open(AppContext app, ConnectionProfile profile,
            java.util.function.Consumer<ReportDefinition> then) {
        File file = choose(false, "JSON", "*.json");
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return ReportDefinition.read(file.toPath());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), then::accept, e -> Fx.error(I18n.t("report.title"), e));
    }

    private static SqlFlavor flavor(AppContext app, ConnectionProfile profile) {
        return app.plugins().byId(profile.driverId()).orElseThrow().flavor();
    }

    private static CompletableFuture<MetadataService.Bound> read(AppContext app, ConnectionProfile profile,
            ReportDefinition definition, Map<String, String> values) {
        SqlFlavor flavor = flavor(app, profile);
        if (ReadOnlySql.problem(definition.query(), flavor).isPresent()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(I18n.t("report.readOnly")));
        }
        ReportDefinition.Statement statement = definition.bind(values, flavor);
        return app.sessions().connect(profile)
                .thenCompose(s -> {
                    try {
                        return s.metadata().queryBound(statement.sql(), statement.values(), MAX_ROWS);
                    } catch (deer.client.db.DatabaseException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                });
    }

    private static List<List<String>> masked(ConnectionProfile profile, MetadataService.Bound bound) {
        List<List<String>> out = new ArrayList<>();
        for (List<String> row : bound.rows().rows()) {
            List<String> values = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                Object v = Masking.apply(profile, bound.tables().get(i), bound.rows().columns().get(i), row.get(i));
                values.add(v == null ? null : v.toString());
            }
            out.add(values);
        }
        return out;
    }

    private static Optional<String> ask(String question, String initial) {
        TextInputDialog dialog = new TextInputDialog(initial);
        dialog.setTitle(I18n.t("report.title"));
        dialog.setHeaderText(null);
        dialog.setContentText(question);
        if (Fx.mainWindow() != null) {
            dialog.initOwner(Fx.mainWindow());
        }
        return dialog.showAndWait();
    }

    private static List<String> list(String written) {
        return Arrays.stream(written.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static File choose(boolean save, String name, String... patterns) {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(name, patterns));
        return save ? FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.mainWindow())
                : FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, Fx.mainWindow());
    }
}
