package deer.client.driver.sqlite;

import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import java.util.List;
import java.util.Set;

/**
 * La manutenzione di SQLite: {@code VACUUM}, {@code ANALYZE},
 * {@code REINDEX}, {@code PRAGMA integrity_check}, {@code quick_check} e
 * {@code optimize}. SQLite non ha utenti né statistiche d'uso.
 */
final class SqliteAdmin implements AdminDialect {
    private final SqlitePlugin plugin;

    SqliteAdmin(SqlitePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<MaintenanceTask> maintenanceTasks(MaintenanceScope scope) {
        List<MaintenanceTask> all = List.of(
                new MaintenanceTask("vacuum", "VACUUM",
                        SqliteText.VACUUM.text(),
                        List.of(), Set.of(MaintenanceScope.DATABASE)),
                new MaintenanceTask("analyze", "ANALYZE", SqliteText.ANALYZE.text(),
                        List.of(), Set.of(MaintenanceScope.TABLE, MaintenanceScope.DATABASE)),
                new MaintenanceTask("reindex", "REINDEX", SqliteText.REINDEX.text(), List.of(),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.INDEX, MaintenanceScope.DATABASE)),
                new MaintenanceTask("integrity", "PRAGMA integrity_check",
                        SqliteText.INTEGRITY.text(), List.of(),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.DATABASE)),
                new MaintenanceTask("quick", "PRAGMA quick_check",
                        SqliteText.QUICK.text(), List.of(),
                        Set.of(MaintenanceScope.DATABASE)),
                new MaintenanceTask("optimize", "PRAGMA optimize",
                        SqliteText.OPTIMIZE.text(), List.of(),
                        Set.of(MaintenanceScope.DATABASE)));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        String what = target == null ? "" : " " + plugin.quoteIdentifier(target.name());
        return switch (task.id()) {
            case "vacuum" -> List.of("VACUUM;");
            case "analyze" -> List.of("ANALYZE" + what + ";");
            case "reindex" -> List.of("REINDEX" + what + ";");
            case "integrity" -> List.of("PRAGMA integrity_check" + (target == null ? "" : "("
                    + plugin.quoteIdentifier(target.name()) + ")") + ";");
            case "quick" -> List.of("PRAGMA quick_check;");
            case "optimize" -> List.of("PRAGMA optimize;");
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }
}
