package deer.client.app.admin;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import javafx.beans.Observable;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * La manutenzione di una tabella, di un indice, di uno schema o del
 * database: si sceglie l'operazione che il dialetto offre per quell'oggetto
 * (per esempio {@code VACUUM}, {@code OPTIMIZE TABLE}, {@code DBCC
 * CHECKTABLE}) e le sue varianti, si vede l'SQL e lo si esegue in
 * background con l'output del server. Su uno schema l'istruzione si scrive
 * per ogni sua tabella.
 */
public final class MaintenanceDialog {
    private MaintenanceDialog() {}

    /** Dove lavora l'operazione, dal tipo del nodo; {@code null} è il database intero. */
    static MaintenanceScope scope(MetaNode target) {
        if (target == null) {
            return MaintenanceScope.DATABASE;
        }
        return switch (target.kind()) {
            case INDEX -> MaintenanceScope.INDEX;
            case SCHEMA, CATALOG, FOLDER -> MaintenanceScope.SCHEMA;
            default -> MaintenanceScope.TABLE;
        };
    }

    /** Vero se il dialetto ha qualche operazione per questo nodo. */
    public static boolean available(DatabasePlugin plugin, MetaNode target) {
        return plugin != null && !plugin.admin().maintenanceTasks(scope(target)).isEmpty();
    }

    /**
     * Apre la finestra.
     *
     * @param target la tabella, l'indice, lo schema (o catalogo), o {@code null} per il database
     */
    public static AdminRunDialog show(AppContext app, ConnectionProfile profile, MetaNode target,
            Consumer<String> openInEditor) {
        DatabasePlugin plugin = RoleEditor.plugin(app, profile).orElseThrow();
        AdminDialect admin = plugin.admin();
        MaintenanceScope scope = scope(target);
        List<MaintenanceTask> tasks = admin.maintenanceTasks(scope);
        String what = target == null ? profile.name() : target.qualifiedName();
        String title = I18n.t("admin.maintenance.title", what);
        if (tasks.isEmpty()) {
            Fx.info(title, I18n.t("admin.maintenance.none", PluginNames.of(plugin)));
            return null;
        }
        ComboBox<MaintenanceTask> task = new ComboBox<>();
        task.getItems().setAll(tasks);
        task.setConverter(new StringConverter<>() {
            @Override
            public String toString(MaintenanceTask t) {
                return t == null ? "" : t.label();
            }

            @Override
            public MaintenanceTask fromString(String s) {
                return null;
            }
        });
        Label description = new Label();
        description.setWrapText(true);
        description.getStyleClass().add("muted");
        FlowPane options = new FlowPane(12, 6);
        IntegerProperty version = new SimpleIntegerProperty();
        List<CheckBox> boxes = new ArrayList<>();
        Label tablesNote = new Label();
        tablesNote.getStyleClass().add("muted");
        List<MetaNode> tables = new ArrayList<>();
        task.valueProperty().addListener((o, a, t) -> {
            description.setText(t == null ? "" : ExplanationTexts.text(t.description()));
            options.getChildren().clear();
            boxes.clear();
            if (t != null) {
                for (String opt : t.options()) {
                    CheckBox box = new CheckBox(opt);
                    box.selectedProperty().addListener((x, y, z) -> version.set(version.get() + 1));
                    boxes.add(box);
                    options.getChildren().add(box);
                }
            }
            version.set(version.get() + 1);
        });
        task.getSelectionModel().selectFirst();
        VBox form = new VBox(8, new HBox(8, new Label(I18n.t("admin.maintenance.task")), task), description, options);
        if (scope == MaintenanceScope.SCHEMA) {
            form.getChildren().add(tablesNote);
            tablesNote.setText(I18n.t("admin.grants.loading"));
            String catalog = target.catalog();
            String schema = target.kind() == MetaKind.CATALOG ? null : target.schema();
            Fx.on(app.sessions().connect(profile).thenCompose(s -> {
                try {
                    // Letto dal database, non dalla cache: su queste tabelle si eseguono istruzioni,
                    // e l'elenco deve essere quello di adesso.
                    return s.metadata().children(MetaNode.folder(MetaKind.TABLE, "", catalog, schema, null));
                } catch (deer.client.db.DatabaseException e) {
                    return java.util.concurrent.CompletableFuture.failedFuture(e);
                }
            }), list -> {
                tables.clear();
                list.stream().filter(n -> n.kind() == MetaKind.TABLE).forEach(tables::add);
                tablesNote.setText(I18n.t("admin.maintenance.tables", tables.size()));
                version.set(version.get() + 1);
            }, e -> tablesNote.setText(Fx.message(e)));
        }
        List<Observable> deps = List.of(version, task.valueProperty());
        return AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title,
                I18n.t("admin.maintenance.header"), form, () -> {
                    MaintenanceTask t = task.getValue();
                    if (t == null) {
                        return List.of();
                    }
                    Set<String> on = new LinkedHashSet<>();
                    boxes.stream().filter(CheckBox::isSelected).forEach(b -> on.add(b.getText()));
                    List<String> sql = new ArrayList<>();
                    if (scope == MaintenanceScope.SCHEMA) {
                        for (MetaNode table : tables) {
                            sql.addAll(admin.maintenanceSql(t, on, table));
                        }
                    } else {
                        sql.addAll(admin.maintenanceSql(t, on, target));
                    }
                    return AdminStatement.of(sql);
                }, deps), openInEditor, null);
    }
}
