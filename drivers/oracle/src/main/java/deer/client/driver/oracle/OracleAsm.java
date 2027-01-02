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
                view("failgroups", FAIL_GROUPS, "SELECT g.name AS group_name, d.failgroup, COUNT(*) AS disks, "
                        + "SUM(d.total_mb) AS total_mb, SUM(d.free_mb) AS free_mb FROM v$asm_disk d "
                        + "JOIN v$asm_diskgroup g ON g.group_number = d.group_number "
                        + "GROUP BY g.name, d.failgroup ORDER BY 1, 2"),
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
                        + "JOIN v$asm_diskgroup g ON g.group_number = o.group_number ORDER BY 1")))
                .onlyWith("SELECT name FROM v$asm_diskgroup WHERE ROWNUM = 1", NO_ASM.text());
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
                out.add(action("add", ADD_DISK, List.of(group,
                        new InstanceAction.Field(FAIL_GROUP.text(), false, true)), r -> r.get("GROUP_NAME") == null
                        && FREE.contains(r.get("HEADER_STATUS")) ? Optional.empty() : Optional.of(DISK_IN_USE.text()),
                        (r, v) -> alter(plugin, v.get(0), "ADD "
                                + (v.get(1).isBlank() ? "" : "FAILGROUP " + plugin.quoteIdentifier(v.get(1).strip()) + " ")
                                + "DISK " + plugin.stringLiteral(r.get("PATH")))));
                out.add(action("drop", DROP_DISK, List.of(), OracleAsm::removal, (r, v) -> alter(plugin,
                        r.get("GROUP_NAME"), "DROP DISK " + plugin.quoteIdentifier(r.get("NAME")))));
            }
            case "groups" -> {
                out.add(action("power", REBALANCE_POWER, List.of(new InstanceAction.Field(POWER.text(), false)), null,
                        (r, v) -> alter(plugin, r.get("NAME"),
                                "REBALANCE POWER " + OracleResources.number(v.get(0)))));
                out.add(new InstanceAction("asm.create", NEW_DISK_GROUP.text(), ASM_NOTE.text(), false,
                        List.of(group, new InstanceAction.Field(DISK_PATHS.text(), false),
                                new InstanceAction.Field(REDUNDANCY.text(), false, true)), null, null,
                        (r, v) -> List.of(AdminStatement.of("CREATE DISKGROUP " + plugin.quoteIdentifier(v.get(0))
                                + " " + redundancy(v.get(2)) + " REDUNDANCY DISK " + OracleResources.names(v.get(1))
                                        .stream().map(plugin::stringLiteral)
                                        .collect(java.util.stream.Collectors.joining(", "))))));
                out.add(action("mount", MOUNT, List.of(), null, (r, v) -> alter(plugin, r.get("NAME"), "MOUNT")));
                out.add(action("dismount", DISMOUNT, List.of(), null, (r, v) ->
                        alter(plugin, r.get("NAME"), "DISMOUNT")));
                out.add(action("attribute", SET_ATTRIBUTE, List.of(new InstanceAction.Field(ATTRIBUTE.text(), false),
                        new InstanceAction.Field(TEXT.text(), false)), null, (r, v) -> alter(plugin, r.get("NAME"),
                                "SET ATTRIBUTE " + plugin.stringLiteral(v.get(0)) + " = "
                                        + plugin.stringLiteral(v.get(1)))));
                // Senza INCLUDING CONTENTS il server rifiuta un gruppo che ha ancora file.
                out.add(new InstanceAction("asm.delete", DROP_DISK_GROUP.text(), ASM_NOTE.text(), true, List.of(),
                        "NAME", null, (r, v) -> List.of(AdminStatement.of(
                                "DROP DISKGROUP " + plugin.quoteIdentifier(r.get("NAME"))))));
            }
            default -> { }
        }
        return out;
    }

    /** Solo le tre parole del comando; vuoto vale NORMAL. */
    static String redundancy(String text) {
        String word = text.isBlank() ? "NORMAL" : text.strip().toUpperCase(java.util.Locale.ROOT);
        if (!Set.of("EXTERNAL", "NORMAL", "HIGH").contains(word)) {
            throw new deer.client.core.ExplainedArgumentException(REDUNDANCY.text());
        }
        return word;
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
