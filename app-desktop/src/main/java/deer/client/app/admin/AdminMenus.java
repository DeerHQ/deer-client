package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.ObjectCommand;
import deer.client.db.admin.ObjectForm;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;

/**
 * Le voci di amministrazione del navigator: il sottomenu «Amministrazione»
 * della connessione e le voci dei nodi (utenti e ruoli, schemi, tabelle,
 * indici, partizioni). Le voci che cambiano qualcosa non compaiono sulle
 * connessioni in sola lettura; tutte passano dall'anteprima di
 * {@link AdminRunDialog}.
 */
public final class AdminMenus {
    private AdminMenus() {}

    /** Il sottomenu della connessione, se il driver si conosce. */
    public static Optional<Menu> connectionMenu(AppContext app, ConnectionProfile p, Consumer<String> editor,
            Runnable changed,
            Consumer<MetaNode> reveal) {
        Optional<DatabasePlugin> plugin = RoleEditor.plugin(app, p);
        if (plugin.isEmpty()) {
            return Optional.empty();
        }
        AdminDialect admin = plugin.get().admin();
        Menu menu = new Menu(I18n.t("admin.menu"));
        if (admin.supportsRoles()) {
            menu.getItems().add(item(I18n.t("admin.menu.roles"),
                    () -> AdminWindow.show(app, p, AdminWindow.Section.ROLES, editor, changed)));
            if (!p.readOnly()) {
                menu.getItems().add(item(I18n.t("admin.menu.newRole"),
                        () -> RoleEditor.edit(app, p, null, editor, changed)));
                menu.getItems().add(item(I18n.t("admin.menu.grants"),
                        () -> PrivilegeMatrix.show(app, p, null, null, editor)));
            }
        }
        if (!p.readOnly() && MaintenanceDialog.available(plugin.get(), null)) {
            menu.getItems().add(item(I18n.t("admin.menu.maintenance"),
                    () -> MaintenanceDialog.show(app, p, null, editor)));
        }
        admin.jobs().ifPresent(jobs -> menu.getItems().add(item(I18n.t("jobs.menu"),
                () -> ServerJobsWindow.show(app, p, jobs, editor))));
        if (admin.upkeep().isPresent()) {
            menu.getItems().add(item(I18n.t("admin.menu.upkeep"), () -> UpkeepWindow.show(app, p, "", "", editor)));
        }
        admin.management().ifPresent(m -> {
            String key = m.managesDatabases() ? "admin.menu.databases" : "admin.menu.parameters";
            menu.getItems().add(item(I18n.t(key), () -> DatabaseWindow.show(app, p, m, editor, null)));
        });
        if (!admin.serverViews().isEmpty()) {
            menu.getItems().add(item(I18n.t("admin.menu.server"),
                    () -> AdminWindow.show(app, p, AdminWindow.Section.SERVER, editor, changed)));
        }
        plugin.get().restore().filter(r -> !RestoreWindow.unavailable(p.id())).ifPresent(restore -> menu.getItems().add(item(I18n.t("admin.menu.restore"),
                () -> RestoreWindow.show(app, p, restore, editor))));
        if (admin.space().isPresent()) {
            menu.getItems().add(item(I18n.t("admin.menu.space"), () -> SpaceWindow.show(app, p)));
        }
        if (!admin.instanceViews().isEmpty()) {
            menu.getItems().add(item(I18n.t("admin.menu.instance"),
                    () -> InstanceWindow.show(app, p, admin, editor)));
        }
        // Un'istanza spenta non ha una sessione: le voci stanno nel menu, non nella finestra «Istanza».
        if (InstanceWindow.offReason(p) == null) {
            admin.instancePower().ifPresent(power -> {
                menu.getItems().add(item(I18n.t("admin.menu.startup"),
                        () -> InstancePowerDialog.startup(app, p, power)));
                menu.getItems().add(item(I18n.t("admin.menu.shutdown"),
                        () -> InstancePowerDialog.shutdown(app, p, power)));
            });
        }
        admin.networkFiles().ifPresent(files -> menu.getItems().add(item(I18n.t("admin.menu.network"),
                () -> NetworkFilesWindow.show(app, p, files))));
        admin.obfuscation().ifPresent(o -> menu.getItems().add(item(I18n.t("admin.menu.obfuscate"),
                () -> ObfuscationWindow.show(app, p, o, editor))));
        MenuItem system = item(I18n.t("admin.menu.system"), () -> SystemWindow.show(app, p));
        String systemOff = SystemWindow.offReason(p);
        if (systemOff != null) {
            system.setDisable(true);
            system.setText(system.getText() + " — " + systemOff);
        }
        menu.getItems().add(system);
        for (var panel : admin.panels()) {
            MenuItem entry = item(ExplanationTexts.text(panel.title()) + "…",
                    () -> InstanceWindow.show(app, p, admin, editor, panel));
            menu.getItems().add(entry);
            PanelProbe.check(app, p, panel, entry);
        }
        for (var area : admin.toolAreas()) {
            menu.getItems().add(item(ExplanationTexts.text(area.title()) + "…",
                    () -> InstanceWindow.show(app, p, admin, editor, area)));
        }
        menu.getItems().add(item(I18n.t("admin.menu.indexes"),
                () -> AdminWindow.show(app, p, AdminWindow.Section.INDEXES, editor, changed)));
        if (plugin.get().keyVault().isPresent()) {
            menu.getItems().add(item(I18n.t("admin.menu.keys"),
                    () -> EncryptionWindow.show(app, p, plugin.get(), editor)));
        }
        if (admin.queryPlans().isPresent()) {
            menu.getItems().add(item(I18n.t("admin.menu.queryGroup"),
                    () -> QueryGroupWindow.show(app, p, plugin.get(), editor)));
        }
        if (admin.slowQueries().isPresent()) {
            menu.getItems().add(item(I18n.t("admin.menu.slowQueries"),
                    () -> AdminWindow.show(app, p, AdminWindow.Section.SLOW_QUERIES, editor, changed)));
        }
        if (admin.serverQueryHistory().isPresent()) {
            menu.getItems().add(item(I18n.t("admin.menu.queryHistory"),
                    () -> ServerQueryHistoryWindow.show(app, p, editor)));
        }
        if (admin.planStore().isPresent()) {
            menu.getItems().add(item(I18n.t("plans.menu"),
                    () -> AdminWindow.show(app, p, AdminWindow.Section.PLANS, editor, changed)));
        }
        admin.performanceHistory().ifPresent(history -> menu.getItems().add(item(I18n.t("admin.menu.history"),
                () -> PerformanceWindow.show(app, p, history, editor))));
        plugin.get().analytics().ifPresent(server -> menu.getItems().add(item(I18n.t("analytics.menu"),
                () -> AnalyticsWindow.show(app, p, server))));
        if (plugin.get().hasReportServer()) {
            menu.getItems().add(item(I18n.t("reports.menu"), () -> ReportsWindow.show(app, p)));
        }
        plugin.get().serviceApi().ifPresent(api -> menu.getItems().add(item(I18n.t("cloud.menu"),
                () -> CloudServiceWindow.show(app, p, api))));
        for (var catalog : plugin.get().catalogs()) {
            String key = "catalog.group." + catalog.id();
            menu.getItems().add(item(I18n.t(key), () -> CatalogWindow.show(app, p, catalog, editor, reveal)));
        }
        return Optional.of(menu);
    }

    /** Le voci di amministrazione di un nodo; vuote se non ne ha. */
    public static List<MenuItem> nodeItems(AppContext app, ConnectionProfile p, MetaNode n, Consumer<String> editor,
            Runnable changed) {
        List<MenuItem> out = new ArrayList<>();
        Optional<DatabasePlugin> plugin = RoleEditor.plugin(app, p);
        if (plugin.isEmpty()) {
            return out;
        }
        AdminDialect admin = plugin.get().admin();
        boolean writable = !p.readOnly();
        if (writable) {
            for (ObjectForm form : admin.forms(n)) {
                out.add(item(ExplanationTexts.text(form.title()) + "…",
                        () -> ObjectFormDialog.show(app, p, form, editor, changed)));
            }
            for (ObjectCommand command : admin.commands(n)) {
                String title = ExplanationTexts.text(command.label());
                out.add(item(title + "…", () -> AdminRunDialog.show(app, p, new AdminRunDialog.Request(title,
                        n.qualifiedName(), null, command::statements, List.of()), editor, changed)));
            }
        }
        switch (n.kind()) {
            case FOLDER -> {
                if (n.folderOf() == MetaKind.JOB) {
                    admin.jobs().ifPresent(jobs -> out.add(item(I18n.t("jobs.menu"),
                            () -> ServerJobsWindow.show(app, p, jobs, editor))));
                } else if (n.folderOf() == MetaKind.ROLE) {
                    out.add(item(I18n.t("admin.menu.roles"),
                            () -> AdminWindow.show(app, p, AdminWindow.Section.ROLES, editor, changed)));
                    if (writable) {
                        out.add(item(I18n.t("admin.menu.newRole"),
                                () -> RoleEditor.edit(app, p, null, editor, changed)));
                    }
                } else if (n.folderOf() == MetaKind.PARTITION && writable && n.table() != null) {
                    admin.partitions().ifPresent(s -> {
                        MetaNode table = PartitionActions.parent(n);
                        if (s.canCreate()) {
                            out.add(item(I18n.t("admin.menu.newPartition"),
                                    () -> PartitionActions.create(app, p, table, editor, changed)));
                        }
                        if (s.canAttach()) {
                            out.add(item(I18n.t("admin.menu.attachPartition"),
                                    () -> PartitionActions.attach(app, p, table, editor, changed)));
                        }
                    });
                }
            }
            case JOB -> admin.jobs().ifPresent(jobs -> out.add(item(I18n.t("jobs.menu"),
                    () -> ServerJobsWindow.show(app, p, jobs, editor))));
            case ROLE -> {
                if (writable) {
                    out.add(item(I18n.t("admin.roles.edit"), () -> RoleEditor.edit(app, p, n.name(), editor,
                            changed)));
                    out.add(item(I18n.t("admin.roles.grants"),
                            () -> PrivilegeMatrix.show(app, p, n.name(), null, editor)));
                    out.add(item(I18n.t("admin.roles.drop"), () -> RoleEditor.drop(app, p, n.name(), editor,
                            changed)));
                }
            }
            case PARTITION -> {
                if (writable) {
                    admin.partitions().ifPresent(s -> {
                        if (s.canAttach()) {
                            out.add(item(I18n.t("admin.menu.detachPartition"),
                                    () -> PartitionActions.detach(app, p, n, editor, changed)));
                        }
                        if (s.canDrop()) {
                            out.add(item(I18n.t("admin.menu.dropPartition"),
                                    () -> PartitionActions.drop(app, p, n, editor, changed)));
                        }
                    });
                }
            }
            case SCHEMA, CATALOG, TABLE, INDEX -> {
                if (n.kind() == MetaKind.CATALOG) {
                    admin.management().filter(m -> m.managesDatabases()).ifPresent(m -> out.add(item(
                            I18n.t("admin.menu.databases"),
                            () -> DatabaseWindow.show(app, p, m, editor, n.name()))));
                }
                if (writable && MaintenanceDialog.available(plugin.get(), n)) {
                    out.add(item(I18n.t("admin.menu.maintenance"), () -> MaintenanceDialog.show(app, p, n, editor)));
                }
                if (admin.upkeep().isPresent() && (n.kind() == MetaKind.SCHEMA || n.kind() == MetaKind.TABLE)) {
                    String table = n.kind() == MetaKind.TABLE ? n.name() : "";
                    out.add(item(I18n.t("admin.menu.upkeep"),
                            () -> UpkeepWindow.show(app, p, n.schema(), table, editor)));
                }
                if (n.kind() != MetaKind.INDEX && n.kind() != MetaKind.TABLE) {
                    if (writable && admin.supportsRoles()) {
                        String container = n.kind() == MetaKind.SCHEMA ? n.schema() : n.name();
                        out.add(item(I18n.t("admin.menu.grants"),
                                () -> PrivilegeMatrix.show(app, p, null, container, editor)));
                    }
                }
                if (n.kind() != MetaKind.INDEX) {
                    plugin.get().textSearch().ifPresent(search -> {
                        String database = n.kind() == MetaKind.CATALOG ? n.name() : n.catalog();
                        out.add(item(I18n.t("textsearch.menu"), () -> deer.client.app.objects.TextSearchWindow.show(
                                app, p, search, database, n.kind() == MetaKind.TABLE ? n : null, editor)));
                    });
                    if (writable && n.kind() == MetaKind.TABLE) {
                        plugin.get().specialIndexes().ifPresent(support -> out.add(item(
                                I18n.t("specialindex.menu"), () -> deer.client.app.objects.SpecialIndexDialog.show(
                                        app, p, support, n, editor, changed))));
                    }
                    String container = switch (n.kind()) {
                        case SCHEMA -> n.schema();
                        case CATALOG -> n.name();
                        default -> n.schema() != null ? n.schema() : n.catalog();
                    };
                    MetaNode only = n.kind() == MetaKind.TABLE ? n : null;
                    out.add(item(I18n.t("admin.menu.indexes"), () -> AdminWindow.show(app, p,
                            AdminWindow.Section.INDEXES, editor, changed).selectIndexTarget(container, only)));
                }
            }
            default -> {
                // Nessuna voce.
            }
        }
        return out;
    }

    /**
     * Il doppio clic: un utente o un ruolo apre il suo editor. Vero se il
     * nodo era di amministrazione.
     */
    public static boolean open(AppContext app, ConnectionProfile p, MetaNode n, Consumer<String> editor,
            Runnable changed) {
        if (n.kind() == MetaKind.ROLE && !p.readOnly()) {
            RoleEditor.edit(app, p, n.name(), editor, changed);
            return true;
        }
        return false;
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> action.run());
        return item;
    }
}
