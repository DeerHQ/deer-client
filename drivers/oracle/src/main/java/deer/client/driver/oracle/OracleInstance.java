package deer.client.driver.oracle;

import static deer.client.driver.oracle.OracleInstanceText.*;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.InstanceAction.Field;
import deer.client.db.admin.InstanceViews;
import deer.client.db.admin.ServerView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Standby, redo, archivio, file di controllo, area di recupero e database collegabili di Oracle. */
final class OracleInstance {
    private OracleInstance() {}

    static List<ServerView> views() {
        return List.of(
                view(InstanceViews.REPLICAS, REPLICAS, "SELECT d.database_role AS role, d.protection_mode, "
                        + "d.open_mode, d.switchover_status, s.name AS metric, s.value, s.time_computed "
                        + "FROM v$database d LEFT JOIN v$dataguard_stats s ON s.name IN ('transport lag', "
                        + "'apply lag', 'apply finish time') ORDER BY s.name", REPLICAS_HELP),
                view("instance.destinations", DESTINATIONS, "SELECT dest_id, dest_name, status, type, "
                        + "database_mode, synchronization_status, gap_status, destination, error "
                        + "FROM v$archive_dest_status WHERE status <> 'INACTIVE' ORDER BY dest_id", PERMISSION),
                view("instance.redo", GROUPS, "SELECT group# AS group_no, thread# AS thread_no, sequence# AS seq, "
                        + "ROUND(bytes / 1048576) AS size_mb, members, archived, status, "
                        + "TO_CHAR(first_time, 'YYYY-MM-DD HH24:MI:SS') AS first_time FROM v$log "
                        + "ORDER BY thread#, group#", PERMISSION),
                view("instance.members", MEMBERS, "SELECT f.group# AS group_no, f.member, f.type, "
                        + "NVL(f.status, 'OK') AS member_status, l.status AS group_status, l.members "
                        + "FROM v$logfile f LEFT JOIN v$log l ON l.group# = f.group# ORDER BY 1, 2", PERMISSION),
                view(InstanceViews.SWITCHES, SWITCHES, "SELECT TO_CHAR(first_time, 'YYYY-MM-DD') AS day, "
                        + "TO_CHAR(first_time, 'HH24') AS hour, COUNT(*) AS switches FROM v$log_history "
                        + "WHERE first_time >= TRUNC(SYSDATE) - 30 GROUP BY TO_CHAR(first_time, 'YYYY-MM-DD'), "
                        + "TO_CHAR(first_time, 'HH24') ORDER BY 1 DESC, 2", PERMISSION),
                view("instance.archive", ARCHIVE, "SELECT log_mode, force_logging, flashback_on FROM v$database",
                        PERMISSION),
                view("instance.controlfiles", CONTROL_FILES, "SELECT name, NVL(status, 'OK') AS status, "
                        + "block_size, file_size_blks FROM v$controlfile ORDER BY name", PERMISSION),
                view(InstanceViews.RECOVERY, RECOVERY, "SELECT name, ROUND(space_limit / 1048576) AS limit_mb, "
                        + "ROUND(space_used / 1048576) AS used_mb, "
                        + "ROUND(space_reclaimable / 1048576) AS reclaimable_mb, "
                        + "ROUND(100 * space_used / NULLIF(space_limit, 0), 1) AS percent_used, "
                        + "(SELECT ROUND(NVL(SUM(blocks * block_size), 0) / 1048576 / 24, 1) FROM v$archived_log "
                        + "WHERE completion_time > SYSDATE - 1 AND standby_dest = 'NO') AS mb_per_hour, "
                        + "number_of_files FROM v$recovery_file_dest WHERE space_limit > 0", PERMISSION),
                view("instance.pdbs", PDBS, "SELECT p.name, p.open_mode, p.restricted, "
                        + "ROUND(p.total_size / 1048576) AS size_mb, (SELECT COUNT(*) FROM v$session s "
                        + "WHERE s.con_id = p.con_id AND s.type = 'USER') AS sessions FROM v$pdbs p "
                        + "WHERE p.name <> 'PDB$SEED' ORDER BY p.name", PERMISSION));
    }

    private static ServerView view(String id, OracleInstanceText title, String sql, OracleInstanceText help) {
        return new ServerView(id, title.text(), sql, help.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        if (viewId.equals(InstanceViews.RECOVERY)) {
            return InstanceViews.recoveryWarnings(rows);
        }
        if (viewId.equals("instance.destinations")) {
            return rows.stream().filter(r -> !r.getOrDefault("ERROR", "").isBlank())
                    .map(r -> Explanation.of(DEST_ERROR, r.get("DEST_NAME"), r.get("ERROR"))).toList();
        }
        return List.of();
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        return switch (viewId) {
            case "instance.redo" -> List.of(
                    simple("redo.switch", SWITCH, SWITCH_NOTE, false, null, "ALTER SYSTEM SWITCH LOGFILE;"),
                    new InstanceAction("redo.addGroup", ADD_GROUP.text(), ADD_GROUP_NOTE.text(), false,
                            List.of(field(GROUP_NUMBER), field(GROUP_FILES), field(GROUP_SIZE)), null, null,
                            (row, v) -> addGroup(plugin, v.get(0), v.get(1), v.get(2))),
                    new InstanceAction("redo.dropGroup", DROP_GROUP.text(), DROP_GROUP_NOTE.text(), true, List.of(),
                            null, OracleInstance::groupRefusal,
                            (row, v) -> one("ALTER DATABASE DROP LOGFILE GROUP " + whole(row.get("GROUP_NO")) + ";")),
                    new InstanceAction("redo.addMember", ADD_MEMBER.text(), ADD_MEMBER_NOTE.text(), true,
                            List.of(field(MEMBER_FILE)), null, null, (row, v) -> {
                                require(!v.get(0).isBlank(), NAME_NEEDED);
                                return one("ALTER DATABASE ADD LOGFILE MEMBER " + plugin.stringLiteral(v.get(0).strip())
                                        + " TO GROUP " + whole(row.get("GROUP_NO")) + ";");
                            }));
            case "instance.members" -> List.of(
                    new InstanceAction("redo.dropMember", DROP_MEMBER.text(), DROP_MEMBER_NOTE.text(), true,
                            List.of(), null, OracleInstance::memberRefusal,
                            (row, v) -> one("ALTER DATABASE DROP LOGFILE MEMBER "
                                    + plugin.stringLiteral(row.get("MEMBER")) + ";")));
            case "instance.pdbs" -> List.of(
                    // Il contenitore si cambia nella sessione dell'editor: si apre l'istruzione, la lancia l'utente.
                    new InstanceAction("pdb.use", OracleInstanceText.USE_PDB.text(),
                            OracleInstanceText.USE_PDB_NOTE.text(), true, List.of(), null,
                            row -> Optional.empty(),
                            (row, v) -> one("ALTER SESSION SET CONTAINER = " + pdb(plugin, row) + ";"), true),
                    new InstanceAction("pdb.open", OPEN.text(), OPEN_NOTE.text(), true, List.of(), null,
                            row -> open(row) ? Optional.of(ALREADY_OPEN.text()) : Optional.empty(),
                            (row, v) -> one("ALTER PLUGGABLE DATABASE " + pdb(plugin, row) + " OPEN;")),
                    new InstanceAction("pdb.close", CLOSE.text(), CLOSE_NOTE.text(), true, List.of(), null,
                            row -> open(row) ? Optional.empty() : Optional.of(NOT_OPEN.text()),
                            (row, v) -> one("ALTER PLUGGABLE DATABASE " + pdb(plugin, row) + " CLOSE IMMEDIATE;")),
                    new InstanceAction("pdb.create", CREATE.text(), CREATE_NOTE.text(), false,
                            List.of(field(NEW_NAME), field(ADMIN_USER), new Field(ADMIN_PASSWORD.text(), true),
                                    field(CONVERT_FROM), field(CONVERT_TO)), null, null,
                            (row, v) -> List.of(create(plugin, v))),
                    new InstanceAction("pdb.clone", CLONE.text(), CLONE_NOTE.text(), true,
                            List.of(field(NEW_NAME), field(CONVERT_FROM), field(CONVERT_TO)), null, null,
                            (row, v) -> {
                                require(!v.get(0).isBlank(), NAME_NEEDED);
                                return one("CREATE PLUGGABLE DATABASE " + plugin.quoteIdentifier(v.get(0).strip())
                                        + " FROM " + pdb(plugin, row) + convert(plugin, v.get(1), v.get(2)) + ";");
                            }),
                    new InstanceAction("pdb.drop", DROP.text(), DROP_NOTE.text(), true, List.of(), "NAME",
                            row -> row.getOrDefault("OPEN_MODE", "").equals("MOUNTED") ? Optional.empty()
                                    : Optional.of(DROP_OPEN.text()),
                            (row, v) -> one("DROP PLUGGABLE DATABASE " + pdb(plugin, row) + " INCLUDING DATAFILES;")));
            default -> List.of();
        };
    }

    private static boolean open(Map<String, String> row) {
        return !row.getOrDefault("OPEN_MODE", "").equals("MOUNTED");
    }

    private static Optional<Explanation> groupRefusal(Map<String, String> row) {
        String status = row.getOrDefault("STATUS", "");
        return status.equals("INACTIVE") || status.equals("UNUSED") ? Optional.empty()
                : Optional.of(Explanation.of(GROUP_IN_USE, status));
    }

    private static Optional<Explanation> memberRefusal(Map<String, String> row) {
        if (InstanceViews.number(row.get("MEMBERS")) <= 1) {
            return Optional.of(LAST_MEMBER.text());
        }
        String status = row.getOrDefault("GROUP_STATUS", "");
        return status.equals("CURRENT") || status.equals("ACTIVE")
                ? Optional.of(Explanation.of(GROUP_IN_USE, status)) : Optional.empty();
    }

    private static List<AdminStatement> addGroup(OraclePlugin plugin, String number, String files, String size) {
        List<String> paths = Arrays.stream(files.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .map(plugin::stringLiteral).toList();
        require(!paths.isEmpty() && size.strip().matches("[1-9]\\d{0,6}")
                && (number.isBlank() || number.strip().matches("[1-9]\\d{0,4}")), SIZE_NEEDED);
        return one("ALTER DATABASE ADD LOGFILE " + (number.isBlank() ? "" : "GROUP " + number.strip() + " ") + "("
                + String.join(", ", paths) + ") SIZE " + size.strip() + "M;");
    }

    private static AdminStatement create(OraclePlugin plugin, List<String> v) {
        require(!v.get(0).isBlank(), NAME_NEEDED);
        String password = v.get(2);
        require(!v.get(1).isBlank() && !password.isEmpty() && password.indexOf('"') < 0, PASSWORD_NEEDED);
        String head = "CREATE PLUGGABLE DATABASE " + plugin.quoteIdentifier(v.get(0).strip()) + " ADMIN USER "
                + plugin.quoteIdentifier(v.get(1).strip()) + " IDENTIFIED BY ";
        String tail = convert(plugin, v.get(3), v.get(4)) + ";";
        String literal = "\"" + password + "\"";
        return new AdminStatement(head + literal + tail, head + "\"" + AdminStatement.MASK + "\"" + tail,
                List.of(literal, password));
    }

    private static String convert(OraclePlugin plugin, String from, String to) {
        return from.isBlank() || to.isBlank() ? "" : " FILE_NAME_CONVERT = (" + plugin.stringLiteral(from.strip())
                + ", " + plugin.stringLiteral(to.strip()) + ")";
    }

    private static String pdb(OraclePlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("NAME"));
    }

    /** Un numero intero letto dal server, mai testo libero dentro l'istruzione. */
    private static long whole(String value) {
        return Long.parseLong(value.strip());
    }

    private static Field field(OracleInstanceText label) {
        return new Field(label.text(), false);
    }

    private static InstanceAction simple(String id, OracleInstanceText label, OracleInstanceText note, boolean row,
            String confirm, String sql) {
        return new InstanceAction(id, label.text(), note.text(), row, List.of(), confirm, null, (r, v) -> one(sql));
    }

    private static List<AdminStatement> one(String sql) {
        return new ArrayList<>(List.of(AdminStatement.of(sql)));
    }

    private static void require(boolean ok, OracleInstanceText problem) {
        if (!ok) {
            throw new ExplainedArgumentException(problem.text());
        }
    }
}
