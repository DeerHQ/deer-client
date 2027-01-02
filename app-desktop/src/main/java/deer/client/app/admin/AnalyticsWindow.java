package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.core.ConnectionProfile;
import deer.client.db.analytics.AnalyticsServer;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Sfoglia, interroga ed elabora i modelli di un {@link AnalyticsServer}. */
public final class AnalyticsWindow {

    /** Le voci sotto ogni database: la chiave del testo e che cosa si chiede. */
    private enum Kind {
        MODELS("MDSCHEMA_CUBES"), MEASURES("MDSCHEMA_MEASURES"), DIMENSIONS("MDSCHEMA_DIMENSIONS"),
        TABLES("SELECT * FROM $SYSTEM.TMSCHEMA_TABLES"), PARTITIONS("SELECT * FROM $SYSTEM.TMSCHEMA_PARTITIONS"),
        ROLES("SELECT * FROM $SYSTEM.TMSCHEMA_ROLES"), SESSIONS("DISCOVER_SESSIONS");

        private final String request;

        Kind(String request) {
            this.request = request;
        }
    }

    private record Node(String database, Kind kind) {
        @Override
        public String toString() {
            if (kind == null) {
                return database;
            }
            String key = "analytics.kind." + kind.name().toLowerCase(Locale.ROOT);
            return I18n.t(key);
        }
    }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final AnalyticsServer server;
    private final TreeView<Node> tree = new TreeView<>(new TreeItem<>(new Node("", null)));
    private final PlainCodeArea query = new PlainCodeArea();
    private final TableView<List<String>> table = new TableView<>();
    private final Label status = new Label();
    private volatile AnalyticsServer.Session session;

    private AnalyticsWindow(AppContext app, ConnectionProfile profile, AnalyticsServer server) {
        this.app = app;
        this.profile = profile;
        this.server = server;
    }

    public static Stage show(AppContext app, ConnectionProfile profile, AnalyticsServer server) {
        return new AnalyticsWindow(app, profile, server).open();
    }

    private Stage open() {
        TextField url = new TextField("https://");
        TextField user = new TextField();
        PasswordField password = new PasswordField();
        url.setPrefColumnCount(28);
        url.setPromptText(I18n.t("analytics.url"));
        user.setPromptText(I18n.t("catalog.field.user"));
        password.setPromptText(I18n.t("catalog.field.password"));
        A11y.name(url, I18n.t("analytics.url"));
        A11y.name(user, I18n.t("catalog.field.user"));
        A11y.name(password, I18n.t("catalog.field.password"));
        ServiceLogin login = new ServiceLogin(app, "analytics", profile.id());
        login.load(url, user, password);
        Button connect = new Button(I18n.t("analytics.connect"));
        connect.setOnAction(e -> {
            login.save(url.getText().strip(), user.getText(), password.getText());
            connect(url.getText().strip(), user.getText(), password);
        });
        Button run = new Button(I18n.t("objects.run"));
        run.setOnAction(e -> runQuery());
        Button cancel = new Button(I18n.t("admin.run.stop"));
        cancel.setOnAction(e -> {
            AnalyticsServer.Session s = session;
            if (s != null) {
                background(() -> {
                    s.cancel();
                    return null;
                }, x -> { });
            }
        });
        FlowPane bar = new FlowPane(8, 8, url, user, password, login.remember(), connect, run, cancel);
        if (!app.policy().apply(profile).readOnly()
                && !deer.client.app.tools.AdminGuard.policy().forbidAdminActions()) {
            for (String command : List.of("process", "backup", "restore")) {
                String key = "analytics." + command;
                Button b = new Button(I18n.t(key));
                b.setOnAction(e -> command(command));
                bar.getChildren().add(b);
            }
            Button role = new Button(I18n.t("analytics.role.edit"));
            role.setOnAction(e -> editRole(false));
            Button removeRole = new Button(I18n.t("analytics.role.delete"));
            removeRole.setOnAction(e -> deleteRole());
            bar.getChildren().addAll(role, removeRole);
        }
        Button script = new Button(I18n.t("analytics.role.script"));
        script.setOnAction(e -> editRole(true));
        bar.getChildren().add(script);
        A11y.name(tree, I18n.t("analytics.models"));
        tree.setShowRoot(false);
        tree.setPrefWidth(220);
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, item) -> {
            if (item != null && item.getValue().kind() != null) {
                load(item.getValue());
            }
        });
        query.getStyleClass().add("mono");
        query.textProperty().addListener((o, a, text) -> query.setStyleSpans(0, DaxMdxHighlighter.highlight(text)));
        A11y.name(query, I18n.t("analytics.query"));
        A11y.name(table, I18n.t("catalog.rows"));
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        SplitPane right = new SplitPane(new org.fxmisc.flowless.VirtualizedScrollPane<>(query), table);
        right.setOrientation(Orientation.VERTICAL);
        right.setDividerPositions(0.3);
        SplitPane split = new SplitPane(tree, right);
        split.setDividerPositions(0.25);
        VBox root = new VBox(8, bar, split, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(split, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("analytics.title", profile.name()), root, 1000, 680);
        stage.setOnHidden(e -> {
            AnalyticsServer.Session s = session;
            if (s != null) {
                CompletableFuture.runAsync(s::close);
            }
        });
        return stage;
    }

    /** La rete sta sempre fuori dal thread grafico. */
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

    private void connect(String url, String user, PasswordField field) {
        char[] password = field.getText().toCharArray();
        field.clear();
        AnalyticsServer.Session old = session;
        session = null;
        tree.getRoot().getChildren().clear();
        background(() -> {
            if (old != null) {
                old.close();
            }
            AnalyticsServer.Session s = server.open(URI.create(url), user, password);
            java.util.Arrays.fill(password, '\0');
            session = s;
            return s.discover("DBSCHEMA_CATALOGS", "");
        }, catalogs -> {
            for (List<String> row : catalogs.rows()) {
                TreeItem<Node> database = new TreeItem<>(new Node(row.getFirst(), null));
                for (Kind kind : Kind.values()) {
                    database.getChildren().add(new TreeItem<>(new Node(row.getFirst(), kind)));
                }
                tree.getRoot().getChildren().add(database);
            }
        });
    }

    private void load(Node node) {
        AnalyticsServer.Session s = session;
        if (s == null) {
            return;
        }
        String request = node.kind().request;
        background(() -> request.startsWith("SELECT") ? s.execute(node.database(), request)
                : s.discover(request, node.kind() == Kind.SESSIONS ? "" : node.database()), this::fill);
    }

    private String database() {
        TreeItem<Node> item = tree.getSelectionModel().getSelectedItem();
        return item == null ? "" : item.getValue().database();
    }

    /** Vero se il testo è solo una lettura: i comandi passano dai pulsanti, con la conferma. */
    static boolean readsOnly(String text) {
        String head = text.replaceAll("(?s)/\\*.*?\\*/|(--|//)[^\n]*", " ").strip().toUpperCase(Locale.ROOT);
        return head.matches("(?s)(EVALUATE|DEFINE|SELECT|WITH)\\b.*");
    }

    private void runQuery() {
        AnalyticsServer.Session s = session;
        String text = query.getText();
        if (s == null) {
            return;
        }
        if (!readsOnly(text)) {
            status.setText(I18n.t("analytics.onlyQueries"));
            return;
        }
        String database = database();
        background(() -> s.execute(database, text), this::fill);
    }

    private void command(String command) {
        AnalyticsServer.Session s = session;
        if (s == null || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
            return;
        }
        String database = database();
        javafx.scene.control.TextInputDialog ask = new javafx.scene.control.TextInputDialog();
        ask.setTitle(I18n.t("analytics.confirm.title"));
        String key = "analytics.ask." + command;
        ask.setHeaderText(I18n.t(key, database));
        String value = ask.showAndWait().orElse("").strip();
        if (value.isEmpty() || database.isEmpty() && !command.equals("restore")) {
            return;
        }
        String tmsl = tmsl(command, database, value);
        if (Fx.confirm(I18n.t("analytics.confirm.title"),
                deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + tmsl)) {
            execute(s, database, tmsl);
        }
    }

    /** Dopo un comando si rilegge la voce aperta, così la data di elaborazione è quella nuova. */
    private void execute(AnalyticsServer.Session s, String database, String tmsl) {
        background(() -> s.execute(database, tmsl), done -> {
            TreeItem<Node> item = tree.getSelectionModel().getSelectedItem();
            if (item != null && item.getValue().kind() != null) {
                load(item.getValue());
            }
        });
    }

    /** Il nome del ruolo della riga scelta nell'elenco dei ruoli. */
    private String chosenRole() {
        TreeItem<Node> item = tree.getSelectionModel().getSelectedItem();
        List<String> row = table.getSelectionModel().getSelectedItem();
        int name = table.getColumns().stream().map(TableColumn::getText).toList().indexOf("Name");
        return item != null && item.getValue().kind() == Kind.ROLES && row != null && name >= 0 ? row.get(name) : null;
    }

    /** Il ruolo scelto come comando TMSL, o la sua modifica dei membri e del permesso. */
    private void editRole(boolean scriptOnly) {
        AnalyticsServer.Session s = session;
        String database = database();
        String name = chosenRole();
        if (s == null) {
            return;
        }
        if (name == null) {
            status.setText(I18n.t("analytics.role.choose"));
            return;
        }
        background(() -> AnalyticsRoles.read(s, database, name), role -> {
            if (scriptOnly) {
                query.replaceText(AnalyticsRoles.createOrReplace(database, role));
                return;
            }
            if (deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
                return;
            }
            ComboBox<String> permission = new ComboBox<>();
            permission.getItems().addAll(AnalyticsRoles.permissions());
            permission.setValue(role.permission());
            TextArea members = new TextArea(String.join("\n", role.members()));
            members.setPrefRowCount(8);
            A11y.name(permission, I18n.t("analytics.role.permission"));
            A11y.name(members, I18n.t("analytics.role.members"));
            VBox box = new VBox(6, new Label(I18n.t("analytics.role.permission")), permission,
                    new Label(I18n.t("analytics.role.members")), members);
            Dialog<ButtonType> ask = new Dialog<>();
            ask.setTitle(I18n.t("analytics.role.edit"));
            ask.setHeaderText(name);
            ask.getDialogPane().setContent(box);
            ask.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            if (ask.showAndWait().filter(ButtonType.OK::equals).isEmpty()) {
                return;
            }
            String tmsl = AnalyticsRoles.createOrReplace(database, new AnalyticsRoles.Role(name, role.description(),
                    permission.getValue(), members.getText().lines().map(String::strip).filter(l -> !l.isEmpty())
                            .toList(), role.providers(), role.filters()));
            if (Fx.confirm(I18n.t("analytics.confirm.title"),
                    deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + tmsl)) {
                execute(s, database, tmsl);
            }
        });
    }

    private void deleteRole() {
        AnalyticsServer.Session s = session;
        String name = chosenRole();
        if (s == null || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
            return;
        }
        if (name == null) {
            status.setText(I18n.t("analytics.role.choose"));
            return;
        }
        String database = database();
        String tmsl = AnalyticsRoles.delete(database, name);
        if (Fx.confirm(I18n.t("analytics.confirm.title"),
                deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + tmsl)) {
            execute(s, database, tmsl);
        }
    }

    /** Il comando TMSL: {@code value} è «tabella/partizione», il file del backup o «database=file». */
    static String tmsl(String command, String database, String value) {
        return switch (command) {
            case "process" -> {
                int slash = value.indexOf('/');
                String object = "\"database\": " + json(database) + (slash < 0 ? ", \"table\": " + json(value)
                        : ", \"table\": " + json(value.substring(0, slash)) + ", \"partition\": "
                                + json(value.substring(slash + 1)));
                yield "{\"refresh\": {\"type\": \"full\", \"objects\": [{" + object + "}]}}";
            }
            case "backup" -> "{\"backup\": {\"database\": " + json(database) + ", \"file\": " + json(value) + "}}";
            default -> {
                int equals = value.indexOf('=');
                yield "{\"restore\": {\"database\": " + json(equals < 0 ? database : value.substring(0, equals))
                        + ", \"file\": " + json(value.substring(equals + 1)) + "}}";
            }
        };
    }

    static String json(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static double number(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private void fill(AnalyticsServer.Table rows) {
        table.getColumns().clear();
        for (int i = 0; i < rows.columns().size(); i++) {
            int index = i;
            TableColumn<List<String>, String> column = new TableColumn<>(rows.columns().get(i));
            column.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().get(index)));
            column.setPrefWidth(160);
            if (rows.numeric(i)) {
                column.setStyle("-fx-alignment: CENTER-RIGHT;");
                column.setComparator(java.util.Comparator.nullsFirst(java.util.Comparator
                        .comparingDouble(AnalyticsWindow::number)));
            }
            table.getColumns().add(column);
        }
        table.getItems().setAll(rows.rows());
        status.setText(I18n.t("admin.view.count", rows.rows().size()));
    }
}
