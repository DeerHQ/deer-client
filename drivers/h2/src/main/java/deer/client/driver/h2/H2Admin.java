package deer.client.driver.h2;

import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import java.util.List;
import java.util.Set;

/** La manutenzione di H2: {@code CHECKPOINT} e {@code ANALYZE}. */
final class H2Admin implements AdminDialect {
    private final H2Plugin plugin;

    H2Admin(H2Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<MaintenanceTask> maintenanceTasks(MaintenanceScope scope) {
        List<MaintenanceTask> all = List.of(
                new MaintenanceTask("checkpoint", "CHECKPOINT",
                        H2Text.CHECKPOINT.text(),
                        List.of("SYNC"), Set.of(MaintenanceScope.DATABASE)),
                new MaintenanceTask("analyze", "ANALYZE", H2Text.ANALYZE.text(), List.of(),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA, MaintenanceScope.DATABASE)));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        return switch (task.id()) {
            case "checkpoint" -> List.of((options.contains("SYNC") ? "CHECKPOINT SYNC" : "CHECKPOINT") + ";");
            case "analyze" -> List.of("ANALYZE" + (target == null ? "" : " TABLE " + plugin.qualified(target)) + ";");
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }
}
