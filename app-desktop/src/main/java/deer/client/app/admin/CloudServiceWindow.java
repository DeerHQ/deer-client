package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.cloud.ServiceApi;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Le risorse del servizio di gestione del cloud: pool, gruppi di failover, regole, istanze gestite. */
public final class CloudServiceWindow {

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ServiceApi api;
    private final ComboBox<ServiceApi.Section> sections = new ComboBox<>();
    private final TableView<List<String>> table = new TableView<>();
    private final FlowPane actions = new FlowPane(8, 8);
    private final Label status = new Label();
    private final List<String> columns = new ArrayList<>();
    private volatile CloudServiceClient client;
    private String subscription = "";
    private String server = "";
    private String instance = "";
    private boolean forbidden;

    private CloudServiceWindow(AppContext app, ConnectionProfile profile, ServiceApi api) {
        this.app = app;
        this.profile = profile;
        this.api = api;
    }

    public static Stage show(AppContext app, ConnectionProfile profile, ServiceApi api) {
        return new CloudServiceWindow(app, profile, api).open();
    }

    private static String name(ServiceApi.Section section) {
        String key = "cloud.section." + section.id();
        return I18n.t(key);
    }

    private static ListCell<ServiceApi.Section> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ServiceApi.Section s, boolean empty) {
                super.updateItem(s, empty);
                setText(empty || s == null ? null : CloudServiceWindow.name(s));
            }
        };
    }

    private Stage open() {
        forbidden = app.policy().apply(profile).readOnly()
                || deer.client.app.tools.AdminGuard.policy().forbidAdminActions();
        sections.getItems().addAll(api.sections());
        sections.setCellFactory(v -> cell());
        sections.setButtonCell(cell());
        sections.setOnAction(e -> load());
        A11y.name(sections, I18n.t("catalog.pages"));
        A11y.name(table, I18n.t("catalog.rows"));
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        VBox root = new VBox(8, sections, actions, table, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(table, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("cloud.title", profile.name()), root, 1000, 620);
        stage.setOnHidden(e -> {
            if (client != null) {
                client.close();
            }
        });
        signIn();
        return stage;
    }

    /** Il gettone viene dall'accesso aziendale della connessione, che funziona anche se il database la rifiuta. */
    private void signIn() {
        if (!profile.options().signIn().token()) {
            status.setText(I18n.t("cloud.needsSignIn"));
            return;
        }
        background(() -> {
            char[] token = app.signIn().serviceToken(profile, api.scope(), () -> false);
            CloudServiceClient c = new CloudServiceClient(api, token);
            Arrays.fill(token, '\0');
            client = c;
            return c.find(profile.host());
        }, found -> {
            subscription = found[0];
            server = found[1];
            sections.getSelectionModel().selectFirst();
        });
    }

    private <T> void background(Callable<T> work, Consumer<T> done) {
        status.setText("…");
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }), value -> {
            status.setText("");
            done.accept(value);
        }, e -> status.setText(Fx.message(e)));
    }

    private ServiceApi.Section section() {
        return sections.getSelectionModel().getSelectedItem();
    }

    private String parent(ServiceApi.Section s) {
        return switch (s.parent()) {
            case SERVER -> server;
            case SUBSCRIPTION -> subscription;
            case INSTANCE -> instance;
        };
    }

    private void load() {
        ServiceApi.Section s = section();
        CloudServiceClient c = client;
        if (s == null || c == null) {
            return;
        }
        table.getColumns().clear();
        table.getItems().clear();
        columns.clear();
        buttons(s);
        String parent = parent(s);
        if (parent.isEmpty()) {
            String key = "cloud.choose." + s.parent().name().toLowerCase(java.util.Locale.ROOT);
            status.setText(I18n.t(key));
            return;
        }
        background(() -> CloudServiceClient.flat(c.list(parent + s.collection(), s.version())), json -> {
            if (section() != s) {
                return;
            }
            List<List<String>> rows = ReportsClient.rows(json, columns);
            table.getColumns().clear();
            for (int i = 0; i < columns.size(); i++) {
                int index = i;
                TableColumn<List<String>, String> column = new TableColumn<>(columns.get(i));
                column.setCellValueFactory(v -> new ReadOnlyStringWrapper(v.getValue().get(index)));
                column.setPrefWidth(170);
                table.getColumns().add(column);
            }
            table.getItems().setAll(rows);
            status.setText(I18n.t("admin.view.count", rows.size()));
        });
    }

    private void buttons(ServiceApi.Section s) {
        actions.getChildren().clear();
        button("catalog.refresh", false, this::load);
        if (s.parent() == ServiceApi.Parent.SUBSCRIPTION) {
            button("cloud.useInstance", true, () -> {
                instance = value("id");
                status.setText(value("name"));
            });
        }
        if (forbidden) {
            return;
        }
        if (!s.template().isEmpty()) {
            button("cloud.new", false, () -> create(s));
            button("cloud.edit", true, () -> change(s));
            button("cloud.delete", true, () -> act(s, "DELETE", value("id"), null));
        }
        if (s.failover()) {
            button("cloud.failover", true, () -> act(s, "POST", value("id") + "/failover", null));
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

    private String value(String column) {
        int i = columns.indexOf(column);
        List<String> row = table.getSelectionModel().getSelectedItem();
        return i < 0 || row == null ? "" : row.get(i);
    }

    private void create(ServiceApi.Section s) {
        if (parent(s).isEmpty()) {
            return;
        }
        TextField name = new TextField();
        A11y.name(name, I18n.t("catalog.field.name"));
        edit(s, s.template(), name, new VBox(6, new Label(I18n.t("catalog.field.name")), name),
                () -> parent(s) + s.collection() + "/" + segment(name.getText().strip()));
    }

    private static String segment(String text) {
        return java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    private void change(ServiceApi.Section s) {
        String id = value("id");
        CloudServiceClient c = client;
        background(() -> c.send("GET", id, s.version(), null),
                json -> edit(s, ReportsClient.pretty(json), null, new VBox(), () -> id));
    }

    private void edit(ServiceApi.Section s, String body, TextField name, VBox above,
            java.util.function.Supplier<String> path) {
        TextArea area = new TextArea(body);
        area.getStyleClass().add("mono");
        area.setPrefSize(640, 380);
        A11y.name(area, I18n.t("reports.body"));
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("cloud.confirm"));
        above.getChildren().add(area);
        above.setSpacing(6);
        dialog.getDialogPane().setContent(above);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK
                && (name == null || !name.getText().isBlank())) {
            act(s, "PUT", path.get(), area.getText());
        }
    }

    /** Ogni richiesta che modifica si mostra intera, con l'avviso di costo o di connessioni che cadono. */
    private void act(ServiceApi.Section s, String method, String path, String body) {
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
            return;
        }
        String warning = method.equals("POST") ? I18n.t("catalog.warn.failover") + "\n\n"
                : s.costly() && method.equals("PUT") ? I18n.t("catalog.warn.cost") + "\n\n" : "";
        String request = method + " " + path + (body == null ? "" : "\n" + body);
        if (!Fx.confirm(I18n.t("cloud.confirm"), warning
                + deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + request)) {
            return;
        }
        CloudServiceClient c = client;
        // Il servizio accetta e prosegue da solo: lo stato si vede aggiornando l'elenco.
        background(() -> c.send(method, path, s.version(), body), done -> load());
    }
}
