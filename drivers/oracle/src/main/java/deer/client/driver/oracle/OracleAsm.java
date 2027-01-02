package deer.client.driver.oracle;

import static deer.client.db.admin.WorkText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.WorkText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Gruppi di dischi ASM: spazio usabile, dischi, ribilanciamento. */
final class OracleAsm {
    static final String PREFIX = "ora.asm.";
    private static final Set<String> FREE = Set.of("CANDIDATE", "PROVISIONED", "FORMER");

    private OracleAsm() {}

    static ServerPanel panel() {
        return new ServerPanel("asm", ASM.text(), List.of(
                view("groups", DISK_GROUPS, "SELECT name, type, state, total_mb, free_mb, required_mirror_free_mb, "
                        + "usable_file_mb, offline_disks FROM v$asm_diskgroup ORDER BY name"),
                view("disks", DISKS, "SELECT g.name AS group_name, d.name, d.path, d.failgroup, d.header_status, "
                        + "d.mode_status, d.total_mb, d.free_mb, d.read_errs, d.write_errs, "
                        + "g.free_mb AS group_free_mb, g.required_mirror_free_mb AS group_required_mb "
                        + "FROM v$asm_disk d LEFT JOIN v$asm_diskgroup g ON g.group_number = d.group_number "
                        + "ORDER BY 1, 4, 2, 3"),
                view("files", FILES, "SELECT g.name AS group_name, a.name, f.type, f.redundancy, f.bytes, "
                        + "a.alias_directory, a.system_created FROM v$asm_alias a "
                        + "JOIN v$asm_diskgroup g ON g.group_number = a.group_number "
                        + "LEFT JOIN v$asm_file f ON f.group_number = a.group_number "
                        + "AND f.file_number = a.file_number ORDER BY 1, 2"),
                view("operations", REBALANCE, "SELECT g.name AS group_name, o.operation, o.state, o.power, "
                        + "o.sofar, o.est_work, o.est_minutes FROM v$asm_operation o "
                        + "JOIN v$asm_diskgroup g ON g.group_number = o.group_number ORDER BY 1")));
    }

    private static ServerView view(String id, WorkText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        boolean full = viewId.equals(PREFIX + "groups") && rows.stream().anyMatch(r -> value(r, "USABLE_FILE_MB") < 0);
        return full ? List.of(NO_MARGIN.text()) : List.of();
    }

    private static long value(Map<String, String> row, String column) {
        String text = row.get(column);
        return text == null || text.isBlank() ? 0 : Long.parseLong(text.strip());
    }

    /** Perché un disco non si può togliere: non è in un gruppo, o lo spazio rimasto non basta a un guasto. */
    static Optional<Explanation> removal(Map<String, String> row) {
        if (row.get("GROUP_NAME") == null) {
            return Optional.of(NOT_IN_GROUP.text());
        }
        long left = value(row, "GROUP_FREE_MB") - value(row, "TOTAL_MB") - value(row, "GROUP_REQUIRED_MB");
        return left < 0 ? Optional.of(NO_MARGIN.text()) : Optional.empty();
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        List<InstanceAction> out = new ArrayList<>();
        InstanceAction.Field group = new InstanceAction.Field(DISK_GROUPS.text(), false);
        switch (viewId.substring(PREFIX.length())) {
            case "disks" -> {
                out.add(action("add", ADD_DISK, List.of(group), r -> r.get("GROUP_NAME") == null
                        && FREE.contains(r.get("HEADER_STATUS")) ? Optional.empty() : Optional.of(DISK_IN_USE.text()),
                        (r, v) -> alter(plugin, v.get(0), "ADD DISK " + plugin.stringLiteral(r.get("PATH")))));
                out.add(action("drop", DROP_DISK, List.of(), OracleAsm::removal, (r, v) -> alter(plugin,
                        r.get("GROUP_NAME"), "DROP DISK " + plugin.quoteIdentifier(r.get("NAME")))));
            }
            case "groups" -> {
                out.add(action("power", REBALANCE_POWER, List.of(new InstanceAction.Field(POWER.text(), false)), null,
                        (r, v) -> alter(plugin, r.get("NAME"),
                                "REBALANCE POWER " + OracleResources.number(v.get(0)))));
                out.add(new InstanceAction("asm.create", NEW_DISK_GROUP.text(), ASM_NOTE.text(), false,
                        List.of(group, new InstanceAction.Field(DISK_PATH.text(), false)), null, null,
                        (r, v) -> List.of(AdminStatement.of("CREATE DISKGROUP " + plugin.quoteIdentifier(v.get(0))
                                + " NORMAL REDUNDANCY DISK " + plugin.stringLiteral(v.get(1))))));
            }
            default -> { }
        }
        return out;
    }

    private static InstanceAction action(String id, WorkText label, List<InstanceAction.Field> fields,
            Function<Map<String, String>, Optional<Explanation>> refusal,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("asm." + id, label.text(), ASM_NOTE.text(), true, fields, null, refusal,
                statements);
    }

    private static List<AdminStatement> alter(OraclePlugin plugin, String group, String clause) {
        return List.of(AdminStatement.of("ALTER DISKGROUP " + plugin.quoteIdentifier(group) + " " + clause));
    }
}
