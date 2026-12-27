package deer.client.driver.duckdb;

import deer.client.db.DbText;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import java.util.List;
import java.util.Set;

/** La manutenzione di DuckDB: {@code CHECKPOINT} e {@code ANALYZE}. */
final class DuckDbAdmin implements AdminDialect {
    private final DuckDbPlugin plugin;

    DuckDbAdmin(DuckDbPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<MaintenanceTask> maintenanceTasks(MaintenanceScope scope) {
        List<MaintenanceTask> all = List.of(
                new MaintenanceTask("checkpoint", "CHECKPOINT",
                        DuckDbText.CHECKPOINT.text(),
                        List.of("FORCE"), Set.of(MaintenanceScope.DATABASE)),
                new MaintenanceTask("analyze", "ANALYZE", DuckDbText.ANALYZE.text(), List.of(),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA, MaintenanceScope.DATABASE)));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        return switch (task.id()) {
            case "checkpoint" -> List.of((options.contains("FORCE") ? "FORCE CHECKPOINT" : "CHECKPOINT") + ";");
            case "analyze" -> List.of("ANALYZE" + (target == null ? "" : " " + plugin.qualified(target)) + ";");
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }
}
