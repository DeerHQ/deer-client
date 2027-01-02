package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DbText;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.DatabaseManagement;
import deer.client.db.admin.DatabaseManagement.Action;
import deer.client.db.admin.DatabaseManagement.Change;
import deer.client.db.admin.DatabaseManagement.Database;
import deer.client.db.admin.DatabaseManagement.NewDatabase;
import deer.client.db.admin.DatabaseManagement.Scope;
import deer.client.db.admin.DatabaseManagement.Session;
import deer.client.db.admin.DatabaseManagement.Setting;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * I database e la configurazione del server. Ogni modifica mostra valore vecchio e nuovo, comando,
 * comando inverso, riavvio e sessioni che chiuderà, e passa da {@link AdminRunDialog}.
 */
public final class DatabaseWindow {
    private record Loaded(Set<Action> actions, List<String> missing, List<Database> databases,
            List<Setting> server) {}

    private record Before(List<Session> sessions, List<String> files) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabaseManagement management;
    private final Consumer<String> openInEditor;
    private final Stage stage;
    private final Label status = new Label();
    private final Label missing = new Label();
    private final Label singleUser = new Label();
    private final Button reopen = new Button(I18n.t("dbadmin.reopen"));
    private final TableView<Database> databases = new TableView<>();
    private final TableView<Setting> properties = new TableView<>();
    private final ObservableList<Setting> parameters = FXCollections.observableArrayList();
    private final TableView<Setting> server = new TableView<>();
    private final Map<Action, Button> actions = new EnumMap<>(Action.class);
    private final CheckBox destructive = new CheckBox(I18n.t("dbadmin.prodDestructive"));
    private Set<Action> allowed = Set.of();
    private String wanted;
    private String detachedName = "";
    private List<String> detachedFiles = List.of();
    private boolean loaded;
    private boolean failed;

    private DatabaseWindow(AppContext app, ConnectionProfile profile, DatabaseManagement management,
            Consumer<String> openInEditor, String database) {
        this.app = app;
        this.profile = profile;
        this.management = management;
        this.openInEditor = openInEditor;
        this.wanted = database;
        status.getStyleClass().add("muted");
        status.setWrapText(true);
        missing.setWrapText(true);
        singleUser.setWrapText(true);
        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        if (management.managesDatabases()) {
            tabs.getTabs().add(new Tab(I18n.t("dbadmin.tab.databases"), databasesPane()));
        }
        tabs.getTabs().add(new Tab(I18n.t("dbadmin.tab.server"), serverPane()));
        VBox.setVgrow(tabs, Priority.ALWAYS);
        Button refresh = new Button(I18n.t("dbadmin.refresh"));
        refresh.setOnAction(e -> reload());
        reopen.setOnAction(e -> reopenFirst());
        for (Node n : List.of(missing, singleUser, reopen)) {
            n.managedProperty().bind(n.visibleProperty());
            n.setVisible(false);
        }
        VBox root = new VBox(8, missing, singleUser, reopen, tabs, refresh, status);
        root.setPadding(new Insets(12));
        stage = AdminWindows.open(I18n.t("dbadmin.title", profile.name()), root, 900, 660);
        // Dopo una connessione caduta lo stato vero si rilegge appena si torna sulla finestra.
        stage.focusedProperty().addListener((o, was, is) -> {
            if (is && failed) {
                reload();
            }
        });
        reload();
    }

    /**
     * Apre la finestra.
     *
     * @param database il database da scegliere, o {@code null}
     */
    public static DatabaseWindow show(AppContext app, ConnectionProfile profile, DatabaseManagement management,
            Consumer<String> openInEditor, String database) {
        return new DatabaseWindow(app, profile, management, openInEditor, database);
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Vero quando la lettura è arrivata, per le prove. */
    public boolean ready() {
        return loaded;
    }

    /** Quanti database e quanti parametri mostra, per le prove. */
    public int databaseCount() {
        return databases.getItems().size();
    }

    public int parameterCount() {
        return parameters.size();
    }

    // ------------------------------------------------------------------ pannelli

    private Node databasesPane() {
        column(databases, "dbadmin.col.name", Database::name);
        column(databases, "dbadmin.col.state", Database::state);
        column(databases, "dbadmin.col.access", Database::access);
        column(databases, "dbadmin.col.recovery", Database::recovery);
        column(databases, "dbadmin.col.owner", Database::owner);
        column(databases, "dbadmin.col.collation", Database::collation);
        A11y.name(databases, I18n.t("dbadmin.tab.databases"));
        column(properties, "dbadmin.col.name", Setting::id);
        column(properties, "dbadmin.col.value", Setting::value);
        A11y.name(properties, I18n.t("dbadmin.properties"));
        databases.getSelectionModel().selectedItemProperty().addListener((o, a, d) -> {
            enable();
            loadProperties(d);
        });
        FlowPane bar = new FlowPane(6, 6);
        button(bar, Action.CREATE, "dbadmin.create", this::create);
        button(bar, Action.RENAME, "dbadmin.rename", this::rename);
        button(bar, Action.OFFLINE, "dbadmin.offline", () -> act(Action.OFFLINE, "dbadmin.offline"));
        button(bar, Action.ONLINE, "dbadmin.online", () -> act(Action.ONLINE, "dbadmin.online"));
        button(bar, Action.SINGLE_USER, "dbadmin.singleUser", () -> act(Action.SINGLE_USER, "dbadmin.singleUser"));
        button(bar, Action.MULTI_USER, "dbadmin.multiUser", () -> act(Action.MULTI_USER, "dbadmin.multiUser"));
        button(bar, Action.DETACH, "dbadmin.detach", () -> act(Action.DETACH, "dbadmin.detach"));
        button(bar, Action.ATTACH, "dbadmin.attach", this::attach);
        button(bar, Action.DROP, "dbadmin.drop", () -> act(Action.DROP, "dbadmin.drop"));
        destructive.setVisible(profile.environment() == Environment.PROD && !profile.readOnly());
        destructive.managedProperty().bind(destructive.visibleProperty());
        destructive.selectedProperty().addListener((o, a, b) -> enable());
        VBox top = new VBox(6, bar, destructive, databases);
        VBox.setVgrow(databases, Priority.ALWAYS);
        VBox bottom = new VBox(6, new Label(I18n.t("dbadmin.properties")), properties);
        VBox.setVgrow(properties, Priority.ALWAYS);
        if (!profile.readOnly()) {
            bottom.getChildren().add(changeButton(properties, this::changeProperty));
        }
        // Per confrontare le query prima e dopo un cambio di compatibilità.
        boolean history = app.plugins().byId(profile.driverId())
                .map(p -> p.admin().serverQueryHistory().isPresent()).orElse(false);
        if (history) {
            Button compare = new Button(I18n.t("dbadmin.queryHistory"));
            compare.setOnAction(e -> ServerQueryHistoryWindow.show(app, profile, openInEditor));
            bottom.getChildren().add(compare);
        }
        SplitPane split = new SplitPane(top, bottom);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        return split;
    }

    private Node serverPane() {
        column(server, "dbadmin.col.name", s -> infoName(s));
        column(server, "dbadmin.col.value", Setting::value);
        column(server, "dbadmin.col.inUse", Setting::inUse);
        column(server, "dbadmin.col.status", DatabaseWindow::stateText);
        A11y.name(server, I18n.t("dbadmin.tab.server"));
        FilteredList<Setting> filtered = new FilteredList<>(parameters);
        server.setItems(filtered);
        TextField filter = new TextField();
        filter.setPromptText(I18n.t("dbadmin.filter"));
        A11y.name(filter, I18n.t("dbadmin.filter"));
        filter.textProperty().addListener((o, a, text) -> {
            String needle = text.strip().toLowerCase(java.util.Locale.ROOT);
            filtered.setPredicate(s -> infoName(s).toLowerCase(java.util.Locale.ROOT).contains(needle));
        });
        VBox box = new VBox(6, filter, server);
        VBox.setVgrow(server, Priority.ALWAYS);
        if (!profile.readOnly()) {
            box.getChildren().add(changeButton(server, this::changeParameter));
        }
        box.setPadding(new Insets(6, 0, 0, 0));
        return box;
    }

    private static String infoName(Setting s) {
        if (s.editable()) {
            return s.id();
        }
        String key = "dbadmin.info." + s.id();
        String text = I18n.t(key);
        return text.equals(key) ? s.id() : text;
    }

    private static String stateText(Setting s) {
        return switch (s.state()) {
            case APPLIED -> "";
            case PENDING -> I18n.t("dbadmin.state.pending");
            case MEMORY_ONLY -> I18n.t("dbadmin.state.memory");
        };
    }

    private static <T> void column(TableView<T> table, String key, Function<T, String> value) {
        TableColumn<T, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(150);
        table.getColumns().add(c);
    }

    private void button(FlowPane bar, Action action, String key, Runnable run) {
        if (profile.readOnly()) {
            return;
        }
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> run.run());
        b.setDisable(true);
        actions.put(action, b);
        bar.getChildren().add(b);
    }

    private Button changeButton(TableView<Setting> table, Consumer<Setting> change) {
        Button b = new Button(I18n.t("dbadmin.change"));
        b.setDisable(true);
        table.getSelectionModel().selectedItemProperty()
                .addListener((o, a, s) -> b.setDisable(s == null || !s.editable()));
        b.setOnAction(e -> change.accept(table.getSelectionModel().getSelectedItem()));
        return b;
    }

    private Database selected() {
        return databases.getSelectionModel().getSelectedItem();
    }

    private void enable() {
        Database d = selected();
        boolean prod = profile.environment() == Environment.PROD && !destructive.isSelected();
        actions.forEach((action, button) -> {
            boolean ok = allowed.contains(action) && switch (action) {
                case CREATE, ATTACH -> true;
                default -> d != null && !d.system() && switch (action) {
                    case OFFLINE, SINGLE_USER -> d.online() && !(action == Action.SINGLE_USER && d.singleUser());
                    case ONLINE -> !d.online();
                    case MULTI_USER -> d.singleUser();
                    case RENAME, DETACH -> d.online();
                    default -> true;
                };
            };
            boolean destroys = switch (action) {
                case RENAME, DROP, OFFLINE, SINGLE_USER, DETACH -> true;
                default -> false;
            };
            button.setDisable(!ok || destroys && prod);
        });
    }

    // ------------------------------------------------------------------ letture

    private <T> CompletableFuture<T> read(deer.client.engine.MetadataService.ConnectionRead<T> work) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(work);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void reload() {
        status.setText(I18n.t("admin.grants.loading"));
        Database previous = selected();
        if (previous != null) {
            wanted = previous.name();
        }
        Fx.on(read(c -> new Loaded(management.actions(c),
                management.missingPermissions(c).stream().map(ExplanationTexts::text).toList(),
                management.databases(c), management.serverSettings(c))), l -> {
            failed = false;
            allowed = l.actions();
            missing.setText(String.join("\n", l.missing()));
            missing.setVisible(!l.missing().isEmpty());
            databases.getItems().setAll(l.databases());
            parameters.setAll(l.server());
            List<String> alone = l.databases().stream().filter(d -> !d.system() && d.singleUser())
                    .map(Database::name).toList();
            singleUser.setText(I18n.t("dbadmin.singleUserFound", String.join(", ", alone)));
            singleUser.setVisible(!alone.isEmpty());
            reopen.setVisible(!alone.isEmpty() && !profile.readOnly());
            l.databases().stream().filter(d -> d.name().equalsIgnoreCase(wanted == null ? "" : wanted)).findFirst()
                    .ifPresent(d -> databases.getSelectionModel().select(d));
            enable();
            status.setText(profile.readOnly() ? I18n.t("objects.readOnlyConnection") : "");
            loaded = true;
        }, e -> {
            failed = true;
            loaded = true;
            status.setText(Fx.message(e));
        });
    }

    private void loadProperties(Database d) {
        properties.getItems().clear();
        if (d == null) {
            return;
        }
        Fx.on(read(c -> management.properties(c, d.name())), list -> {
            if (d.equals(selected())) {
                properties.getItems().setAll(list);
            }
        }, e -> status.setText(Fx.message(e)));
    }

    // ------------------------------------------------------------------ modifiche

    private Optional<String> ask(String title, String label, String current, List<String> choices) {
        Dialog<String> dialog;
        if (choices.isEmpty()) {
            TextInputDialog input = new TextInputDialog(current);
            dialog = input;
        } else {
            dialog = new ChoiceDialog<>(choices.contains(current) ? current : choices.getFirst(), choices);
        }
        dialog.setTitle(title);
        dialog.setHeaderText(label);
        dialog.initOwner(stage);
        return dialog.showAndWait().map(String::strip);
    }

    private void changeProperty(Setting s) {
        Database d = selected();
        if (d == null || s == null) {
            return;
        }
        String title = I18n.t("dbadmin.run.title", d.name());
        ask(title, s.id(), s.value(), s.choices()).filter(v -> !v.equals(s.value()) && !v.isEmpty())
                .ifPresent(v -> guarded(title, () -> propose(title,
                        I18n.t("dbadmin.oldNew", s.id(), s.value(), v), management.alter(d.name(), s, v), d, null)));
    }

    private void changeParameter(Setting s) {
        if (s == null) {
            return;
        }
        String title = I18n.t("dbadmin.run.title", profile.name());
        ask(title, s.id(), s.value(), s.choices()).ifPresent(v -> {
            Scope scope = Scope.BOTH;
            if (management.hasScopes() && !s.restart()) {
                List<String> labels = List.of(I18n.t("dbadmin.scope.both"), I18n.t("dbadmin.scope.memory"),
                        I18n.t("dbadmin.scope.file"));
                Optional<String> chosen = ask(title, I18n.t("dbadmin.scope"), labels.getFirst(), labels);
                if (chosen.isEmpty()) {
                    return;
                }
                scope = List.of(Scope.BOTH, Scope.MEMORY, Scope.FILE).get(labels.indexOf(chosen.get()));
            }
            Scope where = scope;
            Fx.on(read(management::instances), instances -> {
                String instance = "";
                if (!instances.isEmpty()) {
                    String all = I18n.t("dbadmin.instance.all");
                    List<String> choices = new java.util.ArrayList<>(List.of(all));
                    choices.addAll(instances);
                    Optional<String> chosen = ask(title, I18n.t("dbadmin.instance"), all, choices);
                    if (chosen.isEmpty()) {
                        return;
                    }
                    instance = chosen.get().equals(all) ? "" : chosen.get();
                }
                String one = instance;
                guarded(title, () -> propose(title, I18n.t("dbadmin.oldNew", s.id(), s.value(), v),
                        management.set(s, v, where, one), null, null));
            }, e -> Fx.error(title, e));
        });
    }

    private void guarded(String title, Runnable build) {
        try {
            build.run();
        } catch (IllegalArgumentException e) {
            Fx.error(title, I18n.t("dbadmin.invalid", e.getMessage()));
        }
    }

    private void rename() {
        Database d = selected();
        if (d == null) {
            return;
        }
        String title = I18n.t("dbadmin.run.title", d.name());
        ask(title, I18n.t("dbadmin.newName"), d.name(), List.of()).filter(v -> !v.isEmpty() && !v.equals(d.name()))
                .ifPresent(v -> guarded(title, () -> propose(title, I18n.t("dbadmin.oldNew",
                        I18n.t("dbadmin.col.name"), d.name(), v),
                        management.act(Action.RENAME, d, v, List.of()), d, null)));
    }

    private void reopenFirst() {
        databases.getItems().stream().filter(d -> !d.system() && d.singleUser()).findFirst().ifPresent(d -> {
            String title = I18n.t("dbadmin.run.title", d.name());
            propose(title, I18n.t("dbadmin.multiUser"), management.act(Action.MULTI_USER, d, null, List.of()), d,
                    null);
        });
    }

    private void act(Action action, String labelKey) {
        Database d = selected();
        if (d == null) {
            return;
        }
        String title = I18n.t("dbadmin.run.title", d.name());
        String header = I18n.t(labelKey) + " " + d.name();
        if (action == Action.DETACH) {
            Fx.on(read(c -> management.files(c, d.name())), files -> guarded(title, () -> {
                detachedName = d.name();
                detachedFiles = files;
                propose(title, header, management.act(action, d, null, files), d, null);
            }), e -> Fx.error(title, e));
        } else {
            guarded(title, () -> propose(title, header, management.act(action, d, null, List.of()), d,
                    action == Action.DROP ? d.name() : null));
        }
    }

    /** Prima di mostrare un'azione che chiude sessioni, le legge. */
    private void propose(String title, String header, Change change, Database database, String typed) {
        if (database != null && change.closesSessions()) {
            Fx.on(read(c -> new Before(management.sessions(c, database.name()), List.of())),
                    before -> confirm(title, header, change, before.sessions(), typed), e -> Fx.error(title, e));
        } else {
            confirm(title, header, change, null, typed);
        }
    }

    private static String sql(List<AdminStatement> statements) {
        return String.join("\n", statements.stream().map(AdminStatement::shown).toList());
    }

    private void confirm(String title, String header, Change change, List<Session> sessions, String typed) {
        StringBuilder text = new StringBuilder();
        text.append(I18n.t("dbadmin.command")).append('\n').append(sql(change.statements())).append("\n\n");
        if (change.inverse().isEmpty()) {
            text.append(I18n.t("dbadmin.noInverse"));
        } else {
            text.append(I18n.t("dbadmin.inverse")).append('\n').append(sql(change.inverse()));
        }
        text.append("\n\n").append(I18n.t(change.restart() ? "dbadmin.restart" : "dbadmin.noRestart"));
        if (change.warning().code() != DbText.NONE) {
            text.append("\n\n").append(ExplanationTexts.text(change.warning()));
        }
        if (sessions != null) {
            text.append("\n\n").append(I18n.t(sessions.isEmpty() ? "dbadmin.noSessions" : "dbadmin.sessions"));
            for (Session s : sessions) {
                text.append('\n').append(String.join(" · ", s.id(), s.user(), s.program(), s.state()));
            }
        }
        TextArea summary = new TextArea(text.toString());
        summary.setEditable(false);
        summary.setPrefRowCount(9);
        summary.getStyleClass().add("mono");
        A11y.name(summary, I18n.t("dbadmin.summary"));
        if (typed == null) {
            open(title, header, summary, change::statements, List.of());
            return;
        }
        TextField name = new TextField();
        name.setPromptText(I18n.t("dbadmin.typeName", typed));
        A11y.name(name, I18n.t("dbadmin.typeName", typed));
        open(title, header, new VBox(6, summary, new Label(I18n.t("dbadmin.typeName", typed)), name), () -> {
            if (!typed.equals(name.getText())) {
                throw new IllegalArgumentException(I18n.t("dbadmin.typeName", typed));
            }
            return change.statements();
        }, List.of(name.textProperty()));
    }

    private void open(String title, String header, Node form, Supplier<List<AdminStatement>> statements,
            List<javafx.beans.Observable> dependencies) {
        AdminRunDialog dialog = AdminRunDialog.show(app, profile,
                new AdminRunDialog.Request(title, header, form, statements, dependencies), openInEditor, null);
        // Anche dopo un errore: un'azione interrotta a metà può lasciare il database a utente singolo.
        dialog.finished().whenComplete((n, e) -> Platform.runLater(this::reload));
    }

    private static TextField field(GridPane grid, int row, String key, List<javafx.beans.Observable> deps) {
        TextField f = new TextField();
        A11y.name(f, I18n.t(key));
        GridPane.setHgrow(f, Priority.ALWAYS);
        grid.addRow(row, new Label(I18n.t(key)), f);
        deps.add(f.textProperty());
        return f;
    }

    private void create() {
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(4);
        List<javafx.beans.Observable> deps = new java.util.ArrayList<>();
        TextField name = field(grid, 0, "dbadmin.col.name", deps);
        TextField owner = field(grid, 1, "dbadmin.col.owner", deps);
        TextField collation = field(grid, 2, "dbadmin.col.collation", deps);
        TextField data = field(grid, 3, "dbadmin.dataFile", deps);
        TextField log = field(grid, 4, "dbadmin.logFile", deps);
        ComboBox<String> recovery = new ComboBox<>(FXCollections.observableArrayList("", "FULL", "BULK_LOGGED",
                "SIMPLE"));
        recovery.setValue("");
        A11y.name(recovery, I18n.t("dbadmin.col.recovery"));
        grid.addRow(5, new Label(I18n.t("dbadmin.col.recovery")), recovery);
        deps.add(recovery.valueProperty());
        VBox form = new VBox(6, grid, new Label(I18n.t("dbadmin.create.inverse")));
        open(I18n.t("dbadmin.run.title", profile.name()), I18n.t("dbadmin.create"), form,
                () -> management.create(new NewDatabase(name.getText(), owner.getText(), collation.getText(),
                        data.getText(), log.getText(), recovery.getValue())).statements(), deps);
    }

    private void attach() {
        TextField name = new TextField(detachedName);
        name.setPromptText(I18n.t("dbadmin.col.name"));
        A11y.name(name, I18n.t("dbadmin.col.name"));
        TextArea files = new TextArea(String.join("\n", detachedFiles));
        files.setPrefRowCount(3);
        A11y.name(files, I18n.t("dbadmin.files"));
        VBox form = new VBox(6, name, new Label(I18n.t("dbadmin.files")), files);
        open(I18n.t("dbadmin.run.title", profile.name()), I18n.t("dbadmin.attach"), form,
                () -> management.act(Action.ATTACH,
                        new Database(name.getText(), "", "", "", "", "", false), null,
                        files.getText().lines().map(String::strip).filter(l -> !l.isEmpty()).toList()).statements(),
                List.of(name.textProperty(), files.textProperty()));
    }
}
