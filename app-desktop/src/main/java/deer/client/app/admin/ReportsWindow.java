package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Cartelle, rapporti, permessi, pianificazioni e sottoscrizioni di un server dei rapporti. */
public final class ReportsWindow {

    private enum Section {
        FOLDERS("Folders"), REPORTS("Reports"), SOURCES("DataSources"), SCHEDULES("Schedules"),
        SUBSCRIPTIONS("Subscriptions"), SYSTEM("System"), EXECUTIONS("");

        private final String path;

        Section(String path) {
            this.path = path;
        }

        boolean editable() {
            return this == SCHEDULES || this == SUBSCRIPTIONS;
        }

        boolean catalogItem() {
            return this == FOLDERS || this == REPORTS || this == SOURCES;
        }
    }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ComboBox<Section> sections = new ComboBox<>();
    private final TableView<List<String>> table = new TableView<>();
    private final FlowPane actions = new FlowPane(8, 8);
    private final Label status = new Label();
    private final List<String> columns = new ArrayList<>();
    private ReportsClient client;
    private final java.util.Set<Section> unavailable = java.util.EnumSet.noneOf(Section.class);
    private final TextField database = new TextField("ReportServer");
    private final javafx.scene.control.CheckBox onlyFailed =
            new javafx.scene.control.CheckBox(I18n.t("reports.onlyFailed"));
    private String historyPath = "";
    private boolean forbidden;

    private ReportsWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    public static Stage show(AppContext app, ConnectionProfile profile) {
        return new ReportsWindow(app, profile).open();
    }

    private static String name(Section section) {
        String key = "reports.section." + section.name().toLowerCase(Locale.ROOT);
        return I18n.t(key);
    }

    /** Le sezioni che il server non offre restano spente, con il motivo. */
    private ListCell<Section> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(Section s, boolean empty) {
                super.updateItem(s, empty);
                boolean off = !empty && s != null && unavailable.contains(s);
                setDisable(off);
                setText(empty || s == null ? null
                        : ReportsWindow.name(s) + (off ? " (" + I18n.t("reports.unavailable") + ")" : ""));
            }
        };
    }

    private Stage open() {
        TextField url = new TextField("https://");
        TextField user = new TextField();
        PasswordField password = new PasswordField();
        url.setPrefColumnCount(28);
        user.setPromptText(I18n.t("catalog.field.user"));
        password.setPromptText(I18n.t("catalog.field.password"));
        A11y.name(url, I18n.t("reports.url"));
        A11y.name(user, I18n.t("catalog.field.user"));
        A11y.name(password, I18n.t("catalog.field.password"));
        var effective = app.policy().apply(profile);
        forbidden = effective.readOnly() || deer.client.app.tools.AdminGuard.policy().forbidAdminActions();
        database.setPrefColumnCount(12);
        A11y.name(database, I18n.t("reports.database"));
        sections.getItems().addAll(Section.values());
        sections.setCellFactory(v -> cell());
        sections.setButtonCell(cell());
        A11y.name(sections, I18n.t("catalog.pages"));
        A11y.name(table, I18n.t("catalog.rows"));
        ServiceLogin login = new ServiceLogin(app, "reports", profile.id());
        login.load(url, user, password);
        Button connect = new Button(I18n.t("analytics.connect"));
        connect.setOnAction(e -> {
            login.save(url.getText().strip(), user.getText(), password.getText());
            char[] secret = password.getText().toCharArray();
            password.clear();
            try {
                if (client != null) {
                    client.close();
                }
                client = new ReportsClient(url.getText().strip(), user.getText(), secret);
                probe();
            } catch (IllegalArgumentException x) {
                status.setText(I18n.t("reports.needsHttps"));
            } finally {
                java.util.Arrays.fill(secret, '\0');
            }
        });
        sections.setOnAction(e -> load());
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        VBox root = new VBox(8, new FlowPane(8, 8, url, user, password, login.remember(), connect, sections), actions, table, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(table, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("reports.title", profile.name()), root, 1000, 640);
        stage.setOnHidden(e -> {
            if (client != null) {
                client.close();
            }
        });
        return stage;
    }

    private <T> void background(Callable<T> work, Consumer<T> done) {
        status.setText("…");
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (ReportsClient.Refused e) {
                String message = e.status == 404 ? I18n.t("reports.unavailable") + " " + e.getMessage()
                        : e.getMessage();
                throw new IllegalStateException(message, e);
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }), value -> {
            status.setText("");
            done.accept(value);
        }, e -> status.setText(Fx.message(e)));
    }

    /** Quali sezioni il server offre: un 404 dice che la versione non ha l'operazione. */
    private void probe() {
        ReportsClient c = client;
        background(() -> {
            java.util.Set<Section> off = java.util.EnumSet.noneOf(Section.class);
            for (Section s : Section.values()) {
                if (s == Section.EXECUTIONS) {
                    continue;
                }
                try {
                    c.send("GET", s == Section.SYSTEM ? s.path : s.path + "?$top=1", null);
                } catch (ReportsClient.Refused e) {
                    if (e.status != 404) {
                        throw e;
                    }
                    off.add(s);
                }
            }
            return off;
        }, off -> {
            unavailable.clear();
            unavailable.addAll(off);
            sections.setButtonCell(cell());
            sections.setCellFactory(v -> cell());
            if (sections.getSelectionModel().getSelectedIndex() == 0) {
                load();
            } else {
                sections.getSelectionModel().selectFirst();
            }
        });
    }

    private Section section() {
        return sections.getSelectionModel().getSelectedItem();
    }

    private void load() {
        Section section = section();
        ReportsClient c = client;
        if (section == null || c == null && section != Section.EXECUTIONS) {
            return;
        }
        table.getColumns().clear();
        table.getItems().clear();
        columns.clear();
        buttons(section);
        if (section == Section.EXECUTIONS) {
            history();
            return;
        }
        background(() -> c.send("GET", section.path, null), json -> {
            columns.clear();
            var list = section == Section.SYSTEM
                    ? new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                            .set("value", new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode().add(json))
                    : json;
            fill(ReportsClient.rows(list, columns));
        });
    }

    private void fill(List<List<String>> rows) {
        table.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            TableColumn<List<String>, String> column = new TableColumn<>(columns.get(i));
            column.setCellValueFactory(v -> new ReadOnlyStringWrapper(v.getValue().get(index)));
            column.setPrefWidth(160);
            table.getColumns().add(column);
        }
        table.getItems().setAll(rows);
        status.setText(I18n.t("admin.view.count", rows.size()));
    }

    /** La storia non è nell'interfaccia REST: si legge dal database del server dei rapporti, sulla connessione. */
    private void history() {
        var sql = app.plugins().byId(profile.driverId())
                .flatMap(p -> p.reportHistorySql(database.getText().strip(), historyPath, onlyFailed.isSelected()));
        if (sql.isEmpty()) {
            return;
        }
        status.setText("…");
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql.get(), 1000);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), found -> {
            if (section() == Section.EXECUTIONS) {
                columns.clear();
                columns.addAll(found.columns());
                fill(found.rows());
            }
        }, e -> status.setText(I18n.t("reports.history.need") + "\n" + Fx.message(e)));
    }

    private void showHistory(String path) {
        historyPath = path;
        sections.getSelectionModel().select(Section.EXECUTIONS);
    }

    private void buttons(Section section) {
        actions.getChildren().clear();
        button("catalog.refresh", false, this::load);
        if (section == Section.EXECUTIONS) {
            if (!historyPath.isEmpty()) {
                button("reports.history.all", false, () -> {
                    historyPath = "";
                    load();
                });
            }
            onlyFailed.setOnAction(e -> load());
            actions.getChildren().addAll(new Label(I18n.t("reports.database")), database, onlyFailed);
            return;
        }
        if (section.catalogItem()) {
            button("reports.permissions", true, this::permissions);
        }
        if (section == Section.REPORTS) {
            button("reports.download", true, this::download);
            button("reports.sources", true, () -> view("Reports(" + value("Id") + ")/DataSources"));
            button("reports.history", true, () -> showHistory(value("Path")));
        }
        if (section == Section.SUBSCRIPTIONS) {
            button("reports.history", true, () -> showHistory(value("Report")));
        }
        if (section.editable() && !forbidden) {
            button("reports.guided", false, this::guided);
            button("reports.new", false, () -> edit("POST", section.path, "{\n}"));
            button("reports.edit", true, this::change);
            button("reports.delete", true, this::delete);
        }
    }

    private void button(String key, boolean onRow, Runnable action) {
        Button b = new Button(I18n.t(key));
        if (onRow) {
            b.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        }
        b.setOnAction(e -> action.run());
        actions.getChildren().add(b);
    }

    private void view(String path) {
        ReportsClient c = client;
        background(() -> c.send("GET", path, null), json -> {
            TextArea area = new TextArea(ReportsClient.pretty(json));
            area.setEditable(false);
            area.getStyleClass().add("mono");
            A11y.name(area, I18n.t("reports.body"));
            AdminWindows.open(path, new VBox(area), 640, 420);
        });
    }

    /** Il modulo produce il JSON, che si rivede prima di inviarlo. */
    private void guided() {
        try {
            if (section() == Section.SCHEDULES) {
                ReportForms.askSchedule().ifPresent(body -> edit("POST", Section.SCHEDULES.path, body));
                return;
            }
            ReportsClient c = client;
            background(() -> {
                List<String> names = new ArrayList<>();
                List<List<String>> rows = ReportsClient.rows(c.send("GET", Section.SCHEDULES.path, null), names);
                int id = names.indexOf("Id");
                int name = names.indexOf("Name");
                return rows.stream().map(r -> List.of(r.get(id), r.get(name))).toList();
            }, schedules -> ReportForms.askSubscription("/", schedules)
                    .ifPresent(body -> edit("POST", Section.SUBSCRIPTIONS.path, body)));
        } catch (java.time.DateTimeException | NumberFormatException x) {
            status.setText(Fx.message(x));
        }
    }

    private String value(String column) {
        int i = columns.indexOf(column);
        List<String> row = table.getSelectionModel().getSelectedItem();
        return i < 0 || row == null ? "" : row.get(i);
    }

    private String item() {
        return section().path + "(" + value("Id") + ")";
    }

    private void permissions() {
        String path = "CatalogItems(" + value("Id") + ")/Policies";
        ReportsClient c = client;
        background(() -> c.send("GET", path, null), json -> edit("PUT", path, ReportsClient.pretty(json)));
    }

    private void change() {
        String path = item();
        ReportsClient c = client;
        background(() -> c.send("GET", path, null), json -> edit("PATCH", path, ReportsClient.pretty(json)));
    }

    private void delete() {
        String path = item();
        if (!deer.client.app.readonly.ReadOnlyNotice.blocked("admin") && confirmed("DELETE " + path)) {
            write("DELETE", path, null);
        }
    }

    /** Il testo JSON da correggere; con la sola lettura si guarda soltanto. */
    private void edit(String method, String path, String json) {
        TextArea area = new TextArea(json);
        area.getStyleClass().add("mono");
        area.setEditable(!forbidden);
        area.setPrefSize(640, 420);
        A11y.name(area, I18n.t("reports.body"));
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("reports.editTitle"));
        dialog.setHeaderText(method + " " + path);
        dialog.getDialogPane().setContent(area);
        if (!forbidden) {
            dialog.getDialogPane().getButtonTypes().add(ButtonType.OK);
        }
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK
                || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
            return;
        }
        String body = area.getText();
        // Il segnaposto non deve diventare la password nuova.
        if (body.contains("********")) {
            status.setText(I18n.t("reports.replaceMask"));
            return;
        }
        if (confirmed(method + " " + path)) {
            write(method, path, body);
        }
    }

    private boolean confirmed(String what) {
        return Fx.confirm(I18n.t("reports.editTitle"),
                deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + what);
    }

    private void write(String method, String path, String body) {
        ReportsClient c = client;
        background(() -> c.send(method, path, body), json -> load());
    }

    private void download() {
        if (deer.client.app.tools.AdminGuard.refuseExport()) {
            return;
        }
        String report = value("Path");
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("reports.editTitle"));
        dialog.setHeaderText(report);
        ComboBox<String> format = new ComboBox<>();
        format.getItems().addAll("PDF", "EXCELOPENXML", "WORDOPENXML", "CSV", "XML");
        format.setValue("PDF");
        TextArea parameters = new TextArea();
        parameters.setPrefRowCount(4);
        A11y.name(format, I18n.t("catalog.field.format"));
        A11y.name(parameters, I18n.t("catalog.field.values"));
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.addRow(0, new Label(I18n.t("catalog.field.format")), format);
        grid.addRow(1, new Label(I18n.t("catalog.field.values")), parameters);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        java.io.File file = FileDialogs.save(FileDialogs.Kind.EXPORT, new javafx.stage.FileChooser(),
                table.getScene().getWindow());
        if (file == null) {
            return;
        }
        ReportsClient c = client;
        String chosen = format.getValue();
        String values = parameters.getText();
        background(() -> {
            c.download(report, chosen, values, file.toPath());
            return null;
        }, x -> status.setText(file.getAbsolutePath()));
    }
}
