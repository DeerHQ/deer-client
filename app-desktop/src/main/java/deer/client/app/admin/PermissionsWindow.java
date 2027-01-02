package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.admin.AccountSetting;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.Permission;
import deer.client.db.admin.PermissionAction;
import deer.client.db.admin.PermissionLevel;
import deer.client.db.admin.PermissionList;
import deer.client.db.admin.Permissions;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.Securable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.Observable;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * I permessi di un utente o di un ruolo: quelli effettivi con la strada da
 * cui arrivano e il divieto che li annulla; concedi, vieta, revoca; confronto
 * con un altro; copia in un utente nuovo; impostazioni e profili.
 */
public final class PermissionsWindow {
    private record Data(PermissionList list, List<RoleInfo> roles) {}

    private static PermissionsWindow last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final AdminDialect admin;
    private final String grantee;
    private final Consumer<String> openInEditor;
    private final TableView<Permissions.Effective> table = A11y.name(new TableView<>(),
            I18n.t("admin.perm.effective"));
    private final Label warning = new Label();
    private final ComboBox<String> other = A11y.name(new ComboBox<>(), I18n.t("admin.perm.compareWith"));
    private final List<Button> needData = new ArrayList<>();
    private Data data;
    private Stage stage;

    private PermissionsWindow(AppContext app, ConnectionProfile profile, String grantee,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.admin = RoleEditor.plugin(app, profile).orElseThrow().admin();
        this.grantee = grantee;
        this.openInEditor = openInEditor;
    }

    /** Apre la finestra dei permessi di un utente o di un ruolo. */
    public static PermissionsWindow show(AppContext app, ConnectionProfile profile, String grantee,
            Consumer<String> openInEditor) {
        PermissionsWindow w = new PermissionsWindow(app, profile, grantee, openInEditor);
        w.build();
        last = w;
        return w;
    }

    /** L'ultima finestra aperta, per le prove. */
    public static PermissionsWindow last() {
        return last;
    }

    public Stage stage() {
        return stage;
    }

    private void build() {
        column(I18n.t("admin.perm.level"), e -> levelName(e.permission().on().level()), 110);
        column(I18n.t("admin.perm.object"), e -> e.permission().on().displayName(), 220);
        column(I18n.t("admin.perm.privilege"), e -> mark(e.permission().privilege()), 190);
        column(I18n.t("admin.perm.path"), e -> path(e.chain()), 260);
        column(I18n.t("admin.perm.state"), e -> e.permission().denied() ? I18n.t("admin.perm.deny")
                : e.deniedBy().isEmpty() ? I18n.t("admin.perm.valid")
                        : I18n.t("admin.perm.deniedBy", path(e.deniedBy())), 220);
        column(I18n.t("admin.perm.grantable"), e -> e.permission().grantable() ? "✓" : "", 80);
        table.setPlaceholder(new Label(I18n.t("admin.perm.empty")));

        FlowPane bar = new FlowPane(8, 6);
        bar.getChildren().add(button("admin.perm.grant", () -> change(PermissionAction.GRANT)));
        if (admin.supportsDeny()) {
            bar.getChildren().add(button("admin.perm.denyButton", () -> change(PermissionAction.DENY)));
        }
        bar.getChildren().add(button("admin.perm.revoke", () -> change(PermissionAction.REVOKE)));
        bar.getChildren().add(button("admin.perm.copy", this::copy));
        if (!admin.accountSettings().isEmpty()) {
            bar.getChildren().add(button("admin.perm.settings", this::settings));
        }
        if (!admin.profileLimits().isEmpty()) {
            bar.getChildren().add(button("admin.perm.newProfile", this::newProfile));
        }
        Button refresh = new Button(I18n.t("tools.refresh"));
        refresh.setOnAction(e -> load());
        other.setPromptText(I18n.t("admin.perm.compareWith"));
        bar.getChildren().addAll(other, button("admin.perm.compare", this::compare), refresh);

        warning.setWrapText(true);
        Label note = new Label(I18n.t("admin.perm.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        VBox root = new VBox(8, warning, bar, table, note);
        root.setPadding(new Insets(10));
        VBox.setVgrow(table, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("admin.perm.title", grantee), root, 1100, 600);
        load();
    }

    private Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setDisable(true);
        b.setOnAction(e -> action.run());
        needData.add(b);
        return b;
    }

    private void column(String title, Function<Permissions.Effective, String> value, double width) {
        TableColumn<Permissions.Effective, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    /** Rilegge i permessi. */
    public CompletableFuture<?> load() {
        CompletableFuture<Data> f = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(c -> new Data(admin.permissions(c), admin.roles(c)));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(f, d -> {
            data = d;
            table.getItems().setAll(Permissions.effective(grantee, d.list(), admin.implicitRoles()));
            // Un elenco parziale si dichiara tale, mai presentato come completo.
            warning.setText(d.list().complete() ? "" : I18n.t("admin.perm.partial"));
            warning.setManaged(!d.list().complete());
            other.getItems().setAll(d.roles().stream().map(admin::grantee).filter(n -> !n.equals(grantee)).toList());
            needData.forEach(b -> b.setDisable(false));
        }, e -> table.setPlaceholder(new Label(Fx.message(e))));
        return f;
    }

    private String mark(String privilege) {
        return admin.powerful(privilege) ? "⚠ " + privilege : privilege;
    }

    private static String path(List<String> chain) {
        return String.join(" → ", chain);
    }

    private static String levelName(PermissionLevel level) {
        String key = "admin.perm.level." + level.name();
        return I18n.t(key);
    }

    private void run(String title, String header, Node form, java.util.function.Supplier<List<AdminStatement>> sql,
            List<Observable> dependencies, Runnable done) {
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, header, form, sql, dependencies),
                openInEditor, () -> {
                    if (done != null) {
                        done.run();
                    }
                    load();
                });
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(6);
        return g;
    }

    private static void row(GridPane g, String key, Node field) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(field);
        g.addRow(g.getRowCount(), label, field);
    }

    // ------------------------------------------------------------------ concedi, vieta, revoca

    private void change(PermissionAction action) {
        ComboBox<PermissionLevel> level = new ComboBox<>();
        level.getItems().setAll(admin.permissionLevels());
        level.setConverter(new StringConverter<>() {
            @Override
            public String toString(PermissionLevel l) {
                return l == null ? "" : levelName(l);
            }

            @Override
            public PermissionLevel fromString(String text) {
                return null;
            }
        });
        TextField schema = new TextField();
        TextField name = new TextField();
        TextField column = new TextField();
        ComboBox<String> privilege = new ComboBox<>();
        CheckBox grantable = new CheckBox(I18n.t("admin.perm.grantable"));
        Label lost = new Label();
        lost.setWrapText(true);
        level.valueProperty().addListener((o, a, l) -> privilege.getItems().setAll(admin.privileges(l)));
        level.getSelectionModel().selectFirst();
        privilege.getSelectionModel().selectFirst();
        Permissions.Effective selected = table.getSelectionModel().getSelectedItem();
        if (selected != null && level.getItems().contains(selected.permission().on().level())) {
            Securable on = selected.permission().on();
            level.setValue(on.level());
            schema.setText(on.schema());
            name.setText(on.name());
            column.setText(on.column());
            privilege.setValue(selected.permission().privilege());
        }
        GridPane g = grid();
        row(g, "admin.perm.level", level);
        row(g, "admin.perm.privilege", privilege);
        row(g, "admin.grants.schema", schema);
        row(g, "admin.perm.object", name);
        row(g, "admin.perm.column", column);
        VBox form = new VBox(6, g);
        if (action == PermissionAction.GRANT) {
            form.getChildren().add(grantable);
        } else if (action == PermissionAction.REVOKE) {
            form.getChildren().add(lost);
        }
        String key = "admin.perm.action." + action.name();
        run(I18n.t(key, grantee), I18n.t("admin.perm.actionHeader"), form, () -> {
            if (privilege.getValue() == null) {
                return List.of();
            }
            Securable on = new Securable(level.getValue(), schema.getText(), name.getText(),
                    level.getValue() == PermissionLevel.COLUMN ? column.getText() : "");
            List<String> others = Permissions.dependents(grantee, on, privilege.getValue(),
                    data.list().permissions());
            lost.setText(others.isEmpty() ? "" : I18n.t("admin.perm.alsoLose", String.join(", ", others)));
            return List.of(admin.permission(action, on, privilege.getValue(), grantee, grantable.isSelected()));
        }, List.of(level.valueProperty(), privilege.valueProperty(), schema.textProperty(), name.textProperty(),
                column.textProperty(), grantable.selectedProperty()), null);
    }

    // ------------------------------------------------------------------ confronto e copia

    private RoleInfo role(String name) {
        return data.roles().stream().filter(r -> admin.grantee(r).equals(name)).findFirst().orElse(null);
    }

    private static RoleSpec spec(RoleInfo r, List<String> memberOf) {
        return new RoleSpec(r.name(), r.host(), r.canLogin(), r.options(), r.validUntil(), r.connectionLimit(),
                memberOf, null);
    }

    private AdminStatement give(Permission p, String to) {
        return admin.permission(p.denied() ? PermissionAction.DENY : PermissionAction.GRANT, p.on(), p.privilege(),
                to, p.grantable());
    }

    private void compare() {
        RoleInfo source = role(grantee);
        RoleInfo target = other.getValue() == null ? null : role(other.getValue());
        if (source == null || target == null) {
            Fx.error(I18n.t("admin.perm.compare"), I18n.t("admin.perm.pickOther"));
            return;
        }
        ListView<String> differences = A11y.name(new ListView<>(), I18n.t("admin.perm.differences"));
        differences.setPrefHeight(150);
        for (String r : source.memberOf()) {
            if (!target.memberOf().contains(r)) {
                differences.getItems().add(I18n.t("admin.perm.onlyRole", source.name(), r));
            }
        }
        for (String r : target.memberOf()) {
            if (!source.memberOf().contains(r)) {
                differences.getItems().add(I18n.t("admin.perm.onlyRole", target.name(), r));
            }
        }
        List<Permissions.Difference> found = Permissions.differences(admin.grantee(source), admin.grantee(target),
                data.list().permissions());
        for (Permissions.Difference d : found) {
            Permission p = d.permission();
            differences.getItems().add((d.onlyFirst() ? source.name() : target.name()) + ": "
                    + (p.denied() ? I18n.t("admin.perm.deny") + " " : "") + p.privilege() + " · "
                    + levelName(p.on().level()) + " " + p.on().displayName());
        }
        if (differences.getItems().isEmpty()) {
            differences.getItems().add(I18n.t("admin.perm.same"));
        }
        run(I18n.t("admin.perm.compareTitle", source.name(), target.name()),
                I18n.t("admin.perm.compareHeader", target.name(), source.name()), differences, () -> {
                    List<AdminStatement> out = new ArrayList<>();
                    // Prima le revoche: dopo cancellerebbero anche ciò che si è appena concesso.
                    found.stream().filter(d -> !d.onlyFirst()).forEach(d -> out.add(admin.permission(
                            PermissionAction.REVOKE, d.permission().on(), d.permission().privilege(), admin.grantee(target),
                            false)));
                    found.stream().filter(Permissions.Difference::onlyFirst)
                            .forEach(d -> out.add(give(d.permission(), admin.grantee(target))));
                    if (!source.memberOf().equals(target.memberOf())) {
                        out.addAll(admin.alterRole(target, spec(target, source.memberOf())));
                    }
                    return out;
                }, List.of(), null);
    }

    private void copy() {
        RoleInfo source = role(grantee);
        if (source == null) {
            return;
        }
        TextField name = new TextField();
        PasswordField password = new PasswordField();
        PasswordField confirm = new PasswordField();
        CheckBox roles = new CheckBox(I18n.t("admin.role.memberOf"));
        CheckBox permissions = new CheckBox(I18n.t("admin.perm.direct"));
        CheckBox options = new CheckBox(I18n.t("admin.role.options"));
        roles.setSelected(true);
        permissions.setSelected(true);
        options.setSelected(true);
        GridPane g = grid();
        row(g, "objects.name", name);
        if (source.canLogin() && admin.roleFeatures().password()) {
            row(g, "admin.role.password", password);
            row(g, "admin.role.passwordConfirm", confirm);
        }
        VBox form = new VBox(6, g, roles, permissions, options);
        run(I18n.t("admin.perm.copyTitle", grantee), I18n.t("admin.perm.copyHeader"), form, () -> {
            if (name.getText().isBlank()) {
                return List.of();
            }
            if (!password.getText().equals(confirm.getText())) {
                throw new IllegalArgumentException(I18n.t("admin.role.passwordMismatch"));
            }
            String newName = name.getText().strip();
            try (Secret secret = password.getText().isEmpty() ? null : Secret.of(password.getText())) {
                List<AdminStatement> out = new ArrayList<>(admin.createRole(new RoleSpec(newName, source.host(),
                        source.canLogin(), options.isSelected() ? source.options() : java.util.Set.of(), "",
                        options.isSelected() ? source.connectionLimit() : -1,
                        roles.isSelected() ? source.memberOf() : List.of(), secret)));
                if (permissions.isSelected()) {
                    data.list().permissions().stream().filter(p -> p.grantee().equals(admin.grantee(source)))
                            .forEach(p -> out.add(give(p, newName)));
                }
                // La creazione di Oracle concede già CREATE SESSION: la stessa istruzione una volta sola.
                return out.stream().distinct().toList();
            }
        }, List.of(name.textProperty(), password.textProperty(), confirm.textProperty(), roles.selectedProperty(),
                permissions.selectedProperty(), options.selectedProperty()), () -> {
                    password.clear();
                    confirm.clear();
                });
    }

    // ------------------------------------------------------------------ impostazioni e profili

    private void settings() {
        ComboBox<AccountSetting> setting = new ComboBox<>();
        setting.getItems().setAll(admin.accountSettings());
        setting.setConverter(new StringConverter<>() {
            @Override
            public String toString(AccountSetting s) {
                if (s == null) {
                    return "";
                }
                String key = "admin.perm.setting." + s.name();
                return I18n.t(key);
            }

            @Override
            public AccountSetting fromString(String text) {
                return null;
            }
        });
        setting.getSelectionModel().selectFirst();
        TextField value = new TextField();
        TextField quota = new TextField("UNLIMITED");
        quota.disableProperty().bind(setting.valueProperty().isNotEqualTo(AccountSetting.QUOTA));
        GridPane g = grid();
        row(g, "admin.perm.setting", setting);
        row(g, "admin.perm.value", value);
        if (admin.accountSettings().contains(AccountSetting.QUOTA)) {
            row(g, "admin.perm.setting.QUOTA", quota);
        }
        run(I18n.t("admin.perm.settingsTitle", grantee), I18n.t("admin.perm.settingsHeader"), g,
                () -> value.getText().isBlank() ? List.of() : List.of(admin.accountSetting(setting.getValue(),
                        grantee, value.getText(), quota.getText())),
                List.of(setting.valueProperty(), value.textProperty(), quota.textProperty()), null);
    }

    private void newProfile() {
        TextField name = new TextField();
        Map<String, TextField> limits = new LinkedHashMap<>();
        GridPane g = grid();
        row(g, "objects.name", name);
        for (String key : admin.profileLimits()) {
            TextField field = A11y.name(new TextField(), key);
            limits.put(key, field);
            g.addRow(g.getRowCount(), new Label(key), field);
        }
        List<Observable> dependencies = new ArrayList<>(List.of(name.textProperty()));
        limits.values().forEach(f -> dependencies.add(f.textProperty()));
        run(I18n.t("admin.perm.newProfile"), I18n.t("admin.perm.profileHeader"), g, () -> {
            Map<String, String> set = new LinkedHashMap<>();
            limits.forEach((k, f) -> {
                if (!f.getText().isBlank()) {
                    set.put(k, f.getText());
                }
            });
            return name.getText().isBlank() || set.isEmpty() ? List.of()
                    : List.of(admin.createProfile(name.getText(), set));
        }, dependencies, null);
    }
}
