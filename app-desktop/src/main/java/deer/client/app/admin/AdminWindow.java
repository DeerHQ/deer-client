package deer.client.app.admin;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.ServerView;
import deer.client.engine.TextRows;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La finestra «Amministrazione» di una connessione: utenti e ruoli, gli
 * elenchi del server del dialetto (estensioni, pubblicazioni, sottoscrizioni,
 * tablespace, privilegi predefiniti), l'analisi degli indici e le query
 * lente. Ogni scheda c'è solo se il dialetto la sa riempire.
 */
public final class AdminWindow {
    /** La scheda da mostrare all'apertura. */
    public enum Section {
        ROLES, SERVER, INDEXES, SLOW_QUERIES, PLANS
    }

    private static AdminWindow last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final AdminDialect admin;
    private final Consumer<String> openInEditor;
    private final Runnable changed;
    private final TabPane tabs = new TabPane();
    private final TableView<RoleInfo> roles = A11y.name(new TableView<>(), I18n.t("nav.folder.roles"));
    private final List<ViewTab> views = new ArrayList<>();
    private Stage stage;
    private IndexAnalysisPane indexes;
    private SlowQueriesPane slow;
    private ServerPlansPane plans;

    private AdminWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor, Runnable changed) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.admin = plugin.admin();
        this.openInEditor = openInEditor;
        this.changed = changed == null ? () -> {} : changed;
    }

    /**
     * Apre la finestra sulla scheda data.
     *
     * @param changed chiamato dopo una modifica riuscita, per aggiornare il navigator
     */
    public static AdminWindow show(AppContext app, ConnectionProfile profile, Section section,
            Consumer<String> openInEditor, Runnable changed) {
        AdminWindow already = OpenWindows.find(AdminWindow.class, profile).orElse(null);
        if (already != null) {
            already.select(section);
            return already;
        }
        DatabasePlugin plugin = RoleEditor.plugin(app, profile).orElseThrow();
        AdminWindow w = new AdminWindow(app, profile, plugin, openInEditor, changed);
        w.build(section);
        OpenWindows.opened(w.stage, w, profile);
        last = w;
        return w;
    }

    /** L'ultima finestra aperta, per le prove. */
    public static AdminWindow last() {
        return last;
    }

    public Stage stage() {
        return stage;
    }

    public IndexAnalysisPane indexes() {
        return indexes;
    }

    public SlowQueriesPane slowQueries() {
        return slow;
    }

    /** Le schede, per le prove. */
    public List<String> tabTitles() {
        return tabs.getTabs().stream().map(Tab::getText).toList();
    }

    private void build(Section section) {
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        if (admin.supportsRoles()) {
            Tab t = new Tab(I18n.t("nav.folder.roles"), rolesPane());
            t.setUserData(Section.ROLES);
            tabs.getTabs().add(t);
        }
        for (ServerView v : admin.serverViews()) {
            ViewTab vt = new ViewTab(v);
            views.add(vt);
            Tab t = new Tab(ExplanationTexts.text(v.title()), vt.root);
            t.setUserData(Section.SERVER);
            tabs.getTabs().add(t);
        }
        indexes = new IndexAnalysisPane(app, profile, plugin, openInEditor);
        Tab ix = new Tab(I18n.t("admin.indexes.title"), indexes);
        ix.setUserData(Section.INDEXES);
        tabs.getTabs().add(ix);
        if (admin.slowQueries().isPresent()) {
            slow = new SlowQueriesPane(app, profile, plugin, openInEditor);
            Tab sq = new Tab(I18n.t("admin.slow.title"), slow);
            sq.setUserData(Section.SLOW_QUERIES);
            tabs.getTabs().add(sq);
        }
        admin.planStore().ifPresent(store -> {
            plans = new ServerPlansPane(app, profile, store, openInEditor);
            Tab t = new Tab(I18n.t("plans.title"), plans);
            t.setUserData(Section.PLANS);
            tabs.getTabs().add(t);
        });
        select(section);
        tabs.getSelectionModel().selectedItemProperty().addListener((o, a, t) -> loadTab(t));
        stage = AdminWindows.open(I18n.t("admin.window.title", profile.name()), new VBox(tabs), 1080, 640);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        loadTab(tabs.getSelectionModel().getSelectedItem());
    }

    private void select(Section section) {
        tabs.getTabs().stream().filter(t -> t.getUserData() == section).findFirst()
                .ifPresent(t -> tabs.getSelectionModel().select(t));
    }

    private void loadTab(Tab t) {
        if (t == null) {
            return;
        }
        if (t.getUserData() == Section.ROLES) {
            loadRoles();
        } else if (t.getUserData() == Section.SLOW_QUERIES && slow != null) {
            slow.load();
        } else if (t.getUserData() == Section.PLANS && plans != null) {
            plans.load();
        } else {
            views.stream().filter(v -> v.root == t.getContent()).findFirst().ifPresent(ViewTab::load);
        }
    }

    // ------------------------------------------------------------------ utenti e ruoli

    private VBox rolesPane() {
        roles.setPlaceholder(new Label(I18n.t("admin.roles.empty")));
        roleColumn(I18n.t("objects.name"), RoleInfo::displayName, 220);
        roleColumn(I18n.t("admin.role.kind"), r -> r.canLogin() ? I18n.t("admin.role.user") : I18n.t("admin.role.role"),
                90);
        roleColumn(I18n.t("admin.role.options"), r -> String.join(", ", r.options()), 240);
        roleColumn(I18n.t("admin.role.memberOf"), r -> String.join(", ", r.memberOf()), 220);
        roleColumn(I18n.t("admin.role.validUntil"), RoleInfo::validUntil, 140);
        roleColumn(I18n.t("admin.role.limit"), r -> r.connectionLimit() < 0 ? "" : String.valueOf(r.connectionLimit()),
                90);
        Button add = new Button(I18n.t("admin.roles.new"));
        add.setOnAction(e -> RoleEditor.edit(app, profile, null, openInEditor, this::rolesChanged));
        Button edit = new Button(I18n.t("admin.roles.edit"));
        edit.setOnAction(e -> selectedRole().ifPresent(r -> RoleEditor.edit(app, profile, r.displayName(),
                openInEditor, this::rolesChanged)));
        Button grants = new Button(I18n.t("admin.roles.grants"));
        grants.setOnAction(e -> PrivilegeMatrix.show(app, profile, selectedRole().map(RoleInfo::displayName)
                .orElse(null), null, openInEditor));
        Button permissions = new Button(I18n.t("admin.roles.permissions"));
        permissions.setOnAction(e -> selectedRole()
                .ifPresent(r -> PermissionsWindow.show(app, profile, admin.grantee(r), openInEditor)));
        Button drop = new Button(I18n.t("admin.roles.drop"));
        drop.setOnAction(e -> selectedRole().ifPresent(r -> RoleEditor.drop(app, profile, r.displayName(),
                openInEditor, this::rolesChanged)));
        Button refresh = new Button(I18n.t("tools.refresh"));
        refresh.setOnAction(e -> loadRoles());
        roles.setRowFactory(tv -> {
            javafx.scene.control.TableRow<RoleInfo> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    RoleEditor.edit(app, profile, row.getItem().displayName(), openInEditor, this::rolesChanged);
                }
            });
            return row;
        });
        HBox bar = new HBox(8, add, edit, grants, drop, refresh);
        if (!admin.permissionLevels().isEmpty()) {
            bar.getChildren().add(3, permissions);
        }
        VBox box = new VBox(8, bar, roles);
        VBox.setVgrow(roles, Priority.ALWAYS);
        box.setPadding(new Insets(10));
        return box;
    }

    private void rolesChanged() {
        loadRoles();
        changed.run();
    }

    private Optional<RoleInfo> selectedRole() {
        return Optional.ofNullable(roles.getSelectionModel().getSelectedItem());
    }

    /** Rilegge utenti e ruoli. */
    public CompletableFuture<List<RoleInfo>> loadRoles() {
        CompletableFuture<List<RoleInfo>> f = RoleEditor.roles(app, profile);
        Fx.on(f, list -> roles.getItems().setAll(list), e -> roles.setPlaceholder(new Label(Fx.message(e))));
        return f;
    }

    private void roleColumn(String title, java.util.function.Function<RoleInfo, String> value, double width) {
        TableColumn<RoleInfo, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        roles.getColumns().add(c);
    }

    // ------------------------------------------------------------------ elenchi del server

    /** Le righe dell'elenco con questo identificatore, rilette; per le prove. */
    public CompletableFuture<TextRows> loadView(String id) {
        return views.stream().filter(v -> v.view.id().equals(id)).findFirst().map(ViewTab::load)
                .orElse(CompletableFuture.failedFuture(new IllegalArgumentException(id)));
    }

    private final class ViewTab {
        final ServerView view;
        /** La query mostrata: quella della vista, o filtrata dal server. */
        private String sql;
        final VBox root = new VBox(8);
        final TableView<List<String>> table = new TableView<>();
        final Label status = new Label();

        private final TextField filter = new TextField();
        private TextRows loaded;

        private void showRows() {
            if (loaded == null) {
                return;
            }
            String wanted = filter.getText().strip().toLowerCase(java.util.Locale.ROOT);
            if (wanted.isEmpty()) {
                fill(table, loaded);
                return;
            }
            fill(table, new TextRows(loaded.columns(), loaded.rows().stream().filter(r -> r.stream()
                    .anyMatch(v -> v != null && v.toLowerCase(java.util.Locale.ROOT).contains(wanted))).toList()));
        }

        Optional<List<String>> selectedRow() {
            return Optional.ofNullable(table.getSelectionModel().getSelectedItem());
        }

        private void runSql(String title, String header, String sql) {
            AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(title, header, List.of(sql)), openInEditor,
                    this::loadAndNotify);
        }

        private void unmask(String user, boolean grant) {
            if (!user.isBlank()) {
                runSql(I18n.t(grant ? "admin.unmask.grant" : "admin.unmask.revoke"), I18n.t("admin.unmask.header"),
                        admin.unmaskSql(user.strip(), grant));
            }
        }

        private void newMask() {
            TextField schema = new TextField("dbo");
            TextField name = new TextField();
            TextField column = new TextField();
            javafx.scene.control.ComboBox<String> function = new javafx.scene.control.ComboBox<>();
            function.getItems().addAll("default()", "email()", "random(1, 100)", "partial(1, \"xxx\", 1)");
            function.setEditable(true);
            function.getSelectionModel().selectFirst();
            GridPane form = new GridPane();
            form.setHgap(8);
            form.setVgap(6);
            form.addRow(0, new Label(I18n.t("admin.grants.schema")), schema);
            form.addRow(1, new Label(I18n.t("sensitive.col.table")), name);
            form.addRow(2, new Label(I18n.t("sensitive.col.column")), column);
            form.addRow(3, new Label(I18n.t("admin.mask.function")), function);
            Button preview = new Button(I18n.t("audit.maskPreview"));
            preview.setOnAction(e -> {
                if (!name.getText().isBlank() && !column.getText().isBlank()) {
                    AuditTools.preview(app, profile, plugin, admin, schema.getText().strip(), name.getText().strip(),
                            column.getText().strip(), function.getValue());
                }
            });
            form.add(preview, 1, 4);
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.mask.new"),
                    I18n.t("admin.mask.header"), form, () -> name.getText().isBlank() || column.getText().isBlank()
                            ? List.of() : List.of(AdminStatement.of(admin.maskSql(schema.getText().strip(),
                                    name.getText().strip(), column.getText().strip(), function.getValue()))),
                    List.of(schema.textProperty(), name.textProperty(), column.textProperty(),
                            function.valueProperty())), openInEditor, this::loadAndNotify);
        }

        ViewTab(ServerView view) {
            this.view = view;
            sql = view.sql();
            A11y.name(table, ExplanationTexts.text(view.title()));
            table.setPlaceholder(new Label(I18n.t("admin.view.empty")));
            Button refresh = new Button(I18n.t("tools.refresh"));
            refresh.setOnAction(e -> load());
            javafx.scene.layout.FlowPane bar = new javafx.scene.layout.FlowPane(8, 6, refresh);
            switch (view.id()) {
                case ServerView.EXTENSIONS -> {
                    Button install = new Button(I18n.t("admin.ext.install"));
                    install.setOnAction(e -> selectedName().ifPresent(this::install));
                    Button remove = new Button(I18n.t("admin.ext.drop"));
                    remove.setOnAction(e -> selectedName().ifPresent(this::dropExtension));
                    bar.getChildren().addAll(install, remove);
                }
                case ServerView.PUBLICATIONS -> {
                    Button add = new Button(I18n.t("admin.pub.new"));
                    add.setOnAction(e -> newPublication());
                    Button remove = new Button(I18n.t("admin.repl.drop"));
                    remove.setOnAction(e -> selectedName().ifPresent(this::dropReplication));
                    bar.getChildren().addAll(add, remove);
                }
                case ServerView.SUBSCRIPTIONS -> {
                    Button add = new Button(I18n.t("admin.sub.new"));
                    add.setOnAction(e -> newSubscription());
                    Button remove = new Button(I18n.t("admin.repl.drop"));
                    remove.setOnAction(e -> selectedName().ifPresent(this::dropReplication));
                    bar.getChildren().addAll(add, remove);
                }
                case ServerView.LOGINS -> bar.getChildren().addAll(LoginActions.buttons(app, profile, admin,
                        this::selectedName, openInEditor, this::loadAndNotify));
                case ServerView.MASKED_COLUMNS -> {
                    Button add = new Button(I18n.t("admin.mask.new"));
                    add.setOnAction(e -> newMask());
                    Button remove = new Button(I18n.t("admin.mask.drop"));
                    remove.setOnAction(e -> selectedRow().ifPresent(r -> runSql(I18n.t("admin.mask.drop"),
                            I18n.t("admin.mask.dropHeader"), admin.dropMaskSql(r.get(0), r.get(1), r.get(2)))));
                    bar.getChildren().addAll(add, remove);
                    bar.getChildren().addAll(AuditTools.maskButtons(app, profile, plugin, admin,
                            () -> table.getSelectionModel().getSelectedItem()));
                }
                case ServerView.UNMASK -> {
                    TextField user = new TextField();
                    user.setPromptText(I18n.t("admin.unmask.user"));
                    A11y.name(user, I18n.t("admin.unmask.user"));
                    Button grant = new Button(I18n.t("admin.unmask.grant"));
                    grant.setOnAction(e -> unmask(user.getText(), true));
                    Button revoke = new Button(I18n.t("admin.unmask.revoke"));
                    revoke.setOnAction(e -> unmask(user.getText().isBlank() ? selectedName().orElse("")
                            : user.getText(), false));
                    bar.getChildren().addAll(user, grant, revoke);
                }
                case ServerView.ROW_POLICIES -> {
                    Button on = new Button(I18n.t("admin.policy.on"));
                    on.setOnAction(e -> selectedRow().ifPresent(r -> runSql(I18n.t("admin.policy.on"),
                            I18n.t("admin.policy.onHeader", r.get(1)), admin.rowPolicySql(r.get(0), r.get(1), true))));
                    Button off = new Button(I18n.t("admin.policy.off"));
                    off.setOnAction(e -> selectedRow().ifPresent(r -> AuditTools.readersThen(app, profile, admin,
                            r.get(3), readers -> runSql(I18n.t("admin.policy.off"),
                                    I18n.t("admin.policy.offHeader", r.get(1), r.get(3)) + readers,
                                    admin.rowPolicySql(r.get(0), r.get(1), false)))));
                    bar.getChildren().addAll(on, off);
                }
                case "auditLog" -> bar.getChildren().addAll(AuditTools.logFilter(app, profile, admin, status,
                        chosen -> {
                            sql = chosen;
                            load();
                        }));
                case "auditSpecs" -> bar.getChildren().add(AuditTools.newRule(app, profile, admin, openInEditor,
                        this::loadAndNotify));
                default -> {
                    // Solo in lettura.
                }
            }
            filter.setPromptText(I18n.t("admin.view.filter"));
            A11y.name(filter, I18n.t("admin.view.filter"));
            filter.textProperty().addListener((o, a, b) -> showRows());
            bar.getChildren().add(filter);
            status.getStyleClass().add("muted");
            status.setWrapText(true);
            root.getChildren().addAll(bar, table, status);
            VBox.setVgrow(table, Priority.ALWAYS);
            root.setPadding(new Insets(10));
        }

        Optional<String> selectedName() {
            List<String> row = table.getSelectionModel().getSelectedItem();
            return row == null || row.isEmpty() ? Optional.empty() : Optional.ofNullable(row.getFirst());
        }

        CompletableFuture<TextRows> load() {
            CompletableFuture<TextRows> f = app.sessions().connect(profile).thenCompose(s -> {
                try {
                    return s.metadata().query(sql, 5000);
                } catch (deer.client.db.DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            });
            Fx.on(f, rows -> {
                loaded = rows;
                showRows();
                status.setText(I18n.t("admin.view.count", rows.rows().size()) + (view.help().message().isEmpty() ? ""
                        : "\n" + ExplanationTexts.text(view.help())));
            }, e -> status.setText(Fx.message(e) + (view.help().message().isEmpty() ? ""
                    : "\n" + ExplanationTexts.text(view.help()))));
            return f;
        }

        void install(String name) {
            TextField schema = new TextField();
            schema.setPromptText(I18n.t("admin.ext.schemaHint"));
            GridPane form = new GridPane();
            form.setHgap(8);
            form.addRow(0, new Label(I18n.t("admin.grants.schema")), schema);
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.ext.installTitle", name),
                    I18n.t("admin.ext.installHeader"), form, () -> List.of(AdminStatement.of(
                            admin.createExtensionSql(name, schema.getText()))), List.of(schema.textProperty())),
                    openInEditor, this::loadAndNotify);
        }

        void dropExtension(String name) {
            CheckBox cascade = new CheckBox(I18n.t("admin.ext.cascade"));
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.ext.dropTitle", name),
                    I18n.t("admin.ext.dropHeader"), cascade, () -> List.of(AdminStatement.of(
                            admin.dropExtensionSql(name, cascade.isSelected()))),
                    List.of(cascade.selectedProperty())), openInEditor, this::loadAndNotify);
        }

        void newPublication() {
            TextField name = new TextField();
            TextField tables = new TextField();
            tables.setPromptText(I18n.t("admin.pub.tablesHint"));
            GridPane form = new GridPane();
            form.setHgap(8);
            form.setVgap(6);
            form.addRow(0, new Label(I18n.t("objects.name")), name);
            form.addRow(1, new Label(I18n.t("admin.pub.tables")), tables);
            GridPane.setHgrow(tables, Priority.ALWAYS);
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.pub.title"),
                    I18n.t("admin.pub.header"), form, () -> name.getText().isBlank() ? List.of()
                            : List.of(AdminStatement.of(admin.createPublicationSql(name.getText().strip(),
                                    split(tables.getText())))),
                    List.of(name.textProperty(), tables.textProperty())), openInEditor, this::load);
        }

        void newSubscription() {
            TextField name = new TextField();
            TextField conninfo = new TextField();
            conninfo.setPromptText("host=… port=5432 dbname=… user=…");
            PasswordField password = new PasswordField();
            password.setPromptText(I18n.t("admin.sub.passwordHint"));
            TextField pubs = new TextField();
            GridPane form = new GridPane();
            form.setHgap(8);
            form.setVgap(6);
            form.addRow(0, new Label(I18n.t("objects.name")), name);
            form.addRow(1, new Label(I18n.t("admin.sub.connection")), conninfo);
            form.addRow(2, new Label(I18n.t("admin.role.password")), password);
            form.addRow(3, new Label(I18n.t("admin.sub.publications")), pubs);
            GridPane.setHgrow(conninfo, Priority.ALWAYS);
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.sub.title"),
                    I18n.t("admin.sub.header"), form, () -> {
                        if (name.getText().isBlank() || conninfo.getText().isBlank()) {
                            return List.of();
                        }
                        String info = conninfo.getText().strip() + (password.getText().isEmpty() ? ""
                                : " password=" + conninfoValue(password.getText()));
                        return List.of(admin.createSubscription(name.getText().strip(), info, split(pubs.getText())));
                    }, List.of(name.textProperty(), conninfo.textProperty(), password.textProperty(),
                            pubs.textProperty())), openInEditor, () -> {
                                password.clear();
                                load();
                            });
        }

        void dropReplication(String name) {
            AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(I18n.t("admin.repl.dropTitle", name),
                    I18n.t("admin.repl.dropHeader"), List.of(admin.dropReplicationSql(view.id(), name))),
                    openInEditor, this::load);
        }

        private void loadAndNotify() {
            load();
            changed.run();
        }
    }

    /** Un valore di una stringa di connessione libpq: tra apici, con apici e barre protetti. */
    static String conninfoValue(String value) {
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** Un elenco separato da virgole o a capo, senza voci vuote. */
    static List<String> split(String text) {
        if (text == null) {
            return List.of();
        }
        return Arrays.stream(text.split("[,\\n]")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    static void fill(TableView<List<String>> table, TextRows rows) {
        table.getColumns().clear();
        for (int i = 0; i < rows.columns().size(); i++) {
            int index = i;
            TableColumn<List<String>, String> c = new TableColumn<>(rows.columns().get(i));
            c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(index < cd.getValue().size()
                    && cd.getValue().get(index) != null ? cd.getValue().get(index) : ""));
            table.getColumns().add(c);
        }
        table.getItems().setAll(rows.rows());
    }

    /** Per le prove: la tabella dell'indice o lo schema scelti. */
    public void selectIndexTarget(String schemaOrCatalog, MetaNode table) {
        indexes.select(schemaOrCatalog, table);
        tabs.getTabs().stream().filter(t -> t.getUserData() == Section.INDEXES).findFirst()
                .ifPresent(t -> tabs.getSelectionModel().select(t));
    }
}
