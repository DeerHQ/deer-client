package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ObjectPrivilege;
import deer.client.db.admin.RoleInfo;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * La matrice dei privilegi di un utente o di un ruolo sulle tabelle e viste
 * di uno schema: una riga per oggetto, una colonna per privilegio, una
 * casella per incrocio. Le caselle partono dai privilegi che il catalogo
 * dice; ogni casella cambiata diventa un {@code GRANT} o un {@code REVOKE}
 * nell'anteprima. Un clic sul nome di un oggetto o di un privilegio cambia
 * tutta la riga o la colonna.
 */
public final class PrivilegeMatrix {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final AdminDialect admin;
    private final ComboBox<RoleInfo> role = new ComboBox<>();
    private final ComboBox<MetaNode> container = new ComboBox<>();
    private final GridPane grid = new GridPane();
    private final Label status = new Label();
    private final IntegerProperty version = new SimpleIntegerProperty();
    private final Map<String, Map<String, CheckBox>> boxes = new HashMap<>();
    private final Map<String, Set<String>> original = new HashMap<>();
    private final Map<String, MetaNode> objects = new HashMap<>();
    private AdminRunDialog dialog;

    private PrivilegeMatrix(AppContext app, ConnectionProfile profile, DatabasePlugin plugin) {
        this.app = app;
        this.profile = profile;
        this.admin = plugin.admin();
    }

    /**
     * Apre la matrice.
     *
     * @param roleName l'utente o il ruolo da scegliere subito ({@link RoleInfo#displayName()}), o {@code null}
     * @param schema lo schema (o catalogo) da scegliere subito, o {@code null}
     */
    public static PrivilegeMatrix show(AppContext app, ConnectionProfile profile, String roleName, String schema,
            Consumer<String> openInEditor) {
        DatabasePlugin plugin = RoleEditor.plugin(app, profile).orElseThrow();
        PrivilegeMatrix m = new PrivilegeMatrix(app, profile, plugin);
        m.open(plugin, roleName, schema, openInEditor);
        return m;
    }

    /** La finestra, per le prove. */
    public AdminRunDialog dialog() {
        return dialog;
    }

    /** La casella di un oggetto e di un privilegio, per le prove; {@code null} se non c'è. */
    public CheckBox box(String object, String privilege) {
        Map<String, CheckBox> row = boxes.get(object);
        return row == null ? null : row.get(privilege);
    }

    private void open(DatabasePlugin plugin, String roleName, String schema, Consumer<String> openInEditor) {
        role.setPromptText(I18n.t("admin.grants.role"));
        role.setConverter(converter(RoleInfo::displayName));
        container.setPromptText(I18n.t("admin.grants.schema"));
        container.setConverter(converter(n -> n == null ? "" : n.name()));
        grid.setHgap(10);
        grid.setVgap(4);
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setPrefViewportHeight(220);
        scroll.setFitToWidth(true);
        status.getStyleClass().add("muted");
        HBox top = new HBox(8, new Label(I18n.t("admin.grants.role")), role, new Label(I18n.t("admin.grants.schema")),
                container);
        VBox form = new VBox(8, top, scroll, status);
        dialog = AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("admin.grants.title", profile.name()), I18n.t("admin.grants.header"), form,
                this::statements, List.of(version, role.valueProperty())), openInEditor, this::reload);
        role.valueProperty().addListener((o, a, b) -> reload());
        container.valueProperty().addListener((o, a, b) -> reload());
        CompletableFuture<List<RoleInfo>> roles = RoleEditor.roles(app, profile);
        CompletableFuture<List<MetaNode>> containers = metadata().thenCompose(md -> cache().roots(md))
                .thenApply(list -> {
                    List<MetaNode> out = list.stream().filter(n -> n.kind() == MetaKind.SCHEMA
                            || n.kind() == MetaKind.CATALOG).toList();
                    if (out.isEmpty() && !plugin.usesSchemas() && !plugin.usesCatalogs()) {
                        return List.of(new MetaNode(MetaKind.CATALOG, profile.name(), null, null, null, null, "",
                                false));
                    }
                    return out;
                });
        Fx.on(roles.thenCombine(containers, (r, c) -> new Object[] {r, c}), pair -> {
            @SuppressWarnings("unchecked")
            List<RoleInfo> r = (List<RoleInfo>) pair[0];
            @SuppressWarnings("unchecked")
            List<MetaNode> c = (List<MetaNode>) pair[1];
            role.getItems().setAll(r);
            container.getItems().setAll(c);
            r.stream().filter(x -> x.displayName().equals(roleName)).findFirst().ifPresent(role::setValue);
            c.stream().filter(x -> Objects.equals(x.name(), schema)).findFirst()
                    .or(() -> c.stream().findFirst()).ifPresent(container::setValue);
        }, e -> status.setText(Fx.message(e)));
    }

    private deer.client.engine.MetadataCache cache() {
        return app.sessions().metadataCache(profile.id());
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenApply(s -> {
            try {
                return s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
    }

    /** Rilegge oggetti e privilegi per il ruolo e lo schema scelti, e ricostruisce la griglia. */
    private void reload() {
        RoleInfo r = role.getValue();
        MetaNode c = container.getValue();
        grid.getChildren().clear();
        boxes.clear();
        original.clear();
        objects.clear();
        version.set(version.get() + 1);
        if (r == null || c == null) {
            return;
        }
        status.setText(I18n.t("admin.grants.loading"));
        String catalog = c.kind() == MetaKind.CATALOG && c.catalog() == null ? c.name() : c.catalog();
        String schema = c.kind() == MetaKind.SCHEMA ? c.schema() : null;
        // Gli elenchi degli oggetti vengono dalla cache del profilo, con gli stessi nodi del
        // navigator: cambiare ruolo non li rilegge. I privilegi si leggono sempre dal database.
        CompletableFuture<List<MetaNode>> tables = metadata().thenCompose(md -> cache().children(md,
                MetadataService.tablesFolder(catalog, schema)).thenCombine(cache().children(md,
                        MetadataService.viewsFolder(catalog, schema)), (a, b) -> {
                            List<MetaNode> all = new ArrayList<>(a);
                            all.addAll(b);
                            return all;
                        }));
        CompletableFuture<List<ObjectPrivilege>> privileges = metadata().thenCompose(md -> md.read(
                conn -> admin.privilegesOf(conn, catalog, schema, r)));
        Fx.on(tables.thenCombine(privileges, (t, p) -> new Object[] {t, p}), pair -> {
            if (r != role.getValue() || c != container.getValue()) {
                return;
            }
            @SuppressWarnings("unchecked")
            List<MetaNode> t = (List<MetaNode>) pair[0];
            @SuppressWarnings("unchecked")
            List<ObjectPrivilege> p = (List<ObjectPrivilege>) pair[1];
            build(t, p);
            status.setText(I18n.t("admin.grants.loaded", t.size(), p.size()));
        }, e -> status.setText(Fx.message(e)));
    }

    private void build(List<MetaNode> tables, List<ObjectPrivilege> current) {
        List<String> privileges = admin.tablePrivileges();
        for (ObjectPrivilege p : current) {
            original.computeIfAbsent(p.object(), k -> new HashSet<>()).add(p.privilege());
        }
        for (int c = 0; c < privileges.size(); c++) {
            String privilege = privileges.get(c);
            Button head = new Button(privilege);
            head.getStyleClass().add("link-button");
            head.setTooltip(new Tooltip(I18n.t("admin.grants.toggleColumn")));
            head.setOnAction(e -> toggle(boxes.values().stream().map(m -> m.get(privilege)).toList()));
            grid.add(head, c + 1, 0);
        }
        int row = 1;
        for (MetaNode t : tables) {
            objects.put(t.name(), t);
            Button name = new Button(t.name());
            name.getStyleClass().add("link-button");
            name.setTooltip(new Tooltip(I18n.t("admin.grants.toggleRow")));
            grid.add(name, 0, row);
            Map<String, CheckBox> cells = new HashMap<>();
            for (int c = 0; c < privileges.size(); c++) {
                String privilege = privileges.get(c);
                CheckBox box = new CheckBox();
                box.setSelected(original.getOrDefault(t.name(), Set.of()).contains(privilege));
                box.setAccessibleText(t.name() + " " + privilege);
                box.selectedProperty().addListener((o, a, b) -> version.set(version.get() + 1));
                cells.put(privilege, box);
                grid.add(box, c + 1, row);
            }
            boxes.put(t.name(), cells);
            name.setOnAction(e -> toggle(List.copyOf(cells.values())));
            row++;
        }
        if (tables.isEmpty()) {
            grid.add(new Label(I18n.t("admin.grants.noObjects")), 0, 1);
        }
        version.set(version.get() + 1);
    }

    /** Accende tutte le caselle, o le spegne se erano già tutte accese. */
    private static void toggle(List<CheckBox> list) {
        boolean all = list.stream().allMatch(CheckBox::isSelected);
        list.forEach(b -> b.setSelected(!all));
    }

    /** I {@code GRANT} e {@code REVOKE} delle caselle cambiate. */
    private List<AdminStatement> statements() {
        RoleInfo r = role.getValue();
        if (r == null) {
            return List.of();
        }
        List<AdminStatement> out = new ArrayList<>();
        List<String> names = new ArrayList<>(boxes.keySet());
        names.sort(String.CASE_INSENSITIVE_ORDER);
        for (String object : names) {
            Set<String> had = original.getOrDefault(object, Set.of());
            for (String privilege : admin.tablePrivileges()) {
                boolean on = boxes.get(object).get(privilege).isSelected();
                if (on && !had.contains(privilege)) {
                    out.add(admin.grant(objects.get(object), privilege, r));
                } else if (!on && had.contains(privilege)) {
                    out.add(admin.revoke(objects.get(object), privilege, r));
                }
            }
        }
        return out;
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> text) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : text.apply(value);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }
}
