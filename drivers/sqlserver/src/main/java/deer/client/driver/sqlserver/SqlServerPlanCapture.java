package deer.client.driver.sqlserver;

import deer.client.db.plan.PlanCapture;
import java.util.List;

/** Con {@code STATISTICS XML} il server aggiunge il piano misurato dopo ogni istruzione. */
final class SqlServerPlanCapture implements PlanCapture {
    @Override
    public String enable() {
        return "SET STATISTICS XML ON";
    }

    @Override
    public String disable() {
        return "SET STATISTICS XML OFF";
    }

    @Override
    public String permissionQuery() {
        return "SELECT HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'SHOWPLAN')";
    }

    @Override
    public String permission() {
        return "SHOWPLAN";
    }

    @Override
    public boolean isPlan(List<String> labels) {
        return labels.size() == 1 && labels.getFirst().endsWith("XML Showplan");
    }
}
