package deer.client.driver.oracle;

import static deer.client.driver.oracle.OracleRestoreText.*;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.InstanceAction.Field;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Punti di ripristino, copertura dei backup e script RMAN. Gli script si scrivono, non si avviano. */
final class OracleRestore {
    static final String PREFIX = "ora.restore.";

    private static final String FORMAT = "'YYYY-MM-DD HH24:MI:SS'";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(ResolverStyle.STRICT);
    /** Il primo SCN ripristinabile dai backup completi. */
    private static final String FIRST_SCN_SQL = "(SELECT MIN(checkpoint_change#) FROM v$backup_datafile "
            + "WHERE file# = 1 AND NVL(incremental_level, 0) = 0)";
    /** Backup, redo, punti e finestra di Flashback come intervalli: da qui la linea del tempo. */
    private static final String TIMELINE_SQL = "SELECT kind, TO_CHAR(from_time, " + FORMAT + ") AS from_time, "
            + "TO_CHAR(to_time, " + FORMAT + ") AS to_time, detail FROM ("
            + "SELECT DECODE(backup_type, 'D', 'FULL', 'I', 'INCREMENTAL', 'ARCHIVELOG') AS kind, "
            + "start_time AS from_time, completion_time AS to_time, 'set ' || set_count || "
            + "NVL2(incremental_level, ' level ' || incremental_level, '') AS detail FROM v$backup_set "
            + "UNION ALL SELECT 'REDO', MIN(first_time), MAX(next_time), 'thread ' || thread# "
            + "FROM v$archived_log WHERE deleted = 'NO' GROUP BY thread# HAVING COUNT(*) > 0 "
            + "UNION ALL SELECT 'RESTORE POINT', CAST(time AS DATE), CAST(time AS DATE), name "
            + "FROM v$restore_point "
            + "UNION ALL SELECT 'FLASHBACK', oldest_flashback_time, SYSDATE, NULL FROM v$flashback_database_log "
            + "WHERE oldest_flashback_time IS NOT NULL) ORDER BY from_time DESC";
    /** La copertura: primo backup completo, ultimo redo e buchi, calcolati dal server. */
    private static final String COVERAGE_SQL = "SELECT d.name AS db_name, d.log_mode, "
            + "TO_CHAR(b.first_backup, " + FORMAT + ") AS first_backup, TO_CHAR(CASE WHEN d.log_mode = "
            + "'ARCHIVELOG' THEN SYSDATE ELSE b.first_backup END, " + FORMAT + ") AS last_redo, "
            + FIRST_SCN_SQL + " AS first_scn, d.current_scn AS last_scn, "
            + "(SELECT COUNT(*) FROM v$archived_log a WHERE a.deleted = 'YES' AND a.backup_count = 0 "
            + "AND a.standby_dest = 'NO' AND a.next_time > b.first_backup) AS missing_logs FROM v$database d, "
            + "(SELECT MIN(completion_time) AS first_backup FROM v$backup_datafile WHERE file# = 1 "
            + "AND NVL(incremental_level, 0) = 0) b";

    private OracleRestore() {}

    static ServerPanel panel() {
        return new ServerPanel("restore", PANEL.text(), List.of(
                view("points", POINTS, "SELECT name, scn, TO_CHAR(time, " + FORMAT + ") AS time, "
                        + "guarantee_flashback_database AS guaranteed, ROUND(storage_size / 1048576) AS size_mb, "
                        + FIRST_SCN_SQL + " AS first_scn FROM v$restore_point ORDER BY scn DESC"),
                view("timeline", TIMELINE, TIMELINE_SQL),
                view("flashback", FLASHBACK, "SELECT d.flashback_on, l.oldest_flashback_scn AS oldest_scn, "
                        + "TO_CHAR(l.oldest_flashback_time, " + FORMAT + ") AS oldest_time, d.current_scn, "
                        + "l.retention_target AS retention_minutes, ROUND(l.flashback_size / 1048576) AS size_mb "
                        + "FROM v$database d LEFT JOIN v$flashback_database_log l ON 1 = 1"),
                view("coverage", COVERAGE, COVERAGE_SQL),
                view("tablespaces", TABLESPACES, "SELECT tablespace_name AS name, status, contents "
                        + "FROM dba_tablespaces WHERE contents = 'PERMANENT' ORDER BY 1"),
                view("pdbs", PDBS, "SELECT name, open_mode FROM v$pdbs WHERE name <> 'PDB$SEED' ORDER BY 1"),
                view("datafiles", DATAFILES, "SELECT file# AS file_no, name, status FROM v$datafile ORDER BY 1")));
    }

    private static ServerView view(String id, OracleRestoreText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        List<Explanation> out = new ArrayList<>();
        for (Map<String, String> r : rows) {
            if (viewId.equals(PREFIX + "flashback") && r.getOrDefault("FLASHBACK_ON", "").equals("NO")) {
                out.add(FLASHBACK_OFF.text());
            }
            if (viewId.equals(PREFIX + "coverage")) {
                if (r.getOrDefault("LOG_MODE", "").equals("NOARCHIVELOG")) {
                    out.add(NOARCHIVELOG.text());
                }
                if (r.getOrDefault("FIRST_BACKUP", "").isEmpty()) {
                    out.add(NO_BACKUP.text());
                }
                String missing = r.getOrDefault("MISSING_LOGS", "0");
                if (!missing.isEmpty() && !missing.equals("0")) {
                    out.add(Explanation.of(MISSING_LOGS, missing));
                }
            }
        }
        return out;
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        return switch (viewId.substring(PREFIX.length())) {
            case "points" -> List.of(
                    create(plugin, "create", CREATE_NORMAL, CREATE_NOTE, ""),
                    create(plugin, "guarantee", CREATE_GUARANTEED, GUARANTEED_NOTE,
                            " GUARANTEE FLASHBACK DATABASE"),
                    new InstanceAction("drop", DROP.text(), DROP_NOTE.text(), true, List.of(), "NAME", null,
                            (row, v) -> List.of(AdminStatement.of("DROP RESTORE POINT "
                                    + plugin.quoteIdentifier(row.get("NAME")) + ";"))),
                    script("toPoint", TO_POINT, LOSS_NOTE, true, List.of(), (row, v) -> {
                        requireScn(row.get("SCN"), row.get("FIRST_SCN"), null);
                        return database("RESTORE POINT " + plugin.quoteIdentifier(row.get("NAME")));
                    }));
            case "coverage" -> List.of(
                    script("toTime", TO_TIME, LOSS_NOTE, true, List.of(TIME),
                            (row, v) -> database(until(covered(row, v.get(0))))),
                    script("toScn", TO_SCN, LOSS_NOTE, true, List.of(SCN), (row, v) -> {
                        requireBackup(row);
                        String at = scn(v.get(0));
                        requireScn(at, row.get("FIRST_SCN"), row.get("LAST_SCN"));
                        return database("SCN " + at);
                    }),
                    script("duplicate", DUPLICATE, SAFE_NOTE, true, List.of(NEW_NAME, FOLDER, TIME, AUX_ALIAS),
                            (row, v) -> duplicate(value(v.get(0)), value(v.get(1)), covered(row, v.get(2)),
                                    value(v.get(3)))));
            case "tablespaces" -> List.of(script("tablespace", TABLESPACE, LOSS_NOTE, true,
                    List.of(TIME, AUXILIARY), (row, v) -> tablespace(plugin.quoteIdentifier(row.get("NAME")),
                            time(v.get(0)), value(v.get(1)))));
            case "pdbs" -> List.of(script("pdb", PDB, LOSS_NOTE, true, List.of(TIME),
                    (row, v) -> pluggable(plugin.quoteIdentifier(row.get("NAME")), time(v.get(0)))));
            case "datafiles" -> List.of(script("datafile", DATAFILE, FILE_NOTE, true, List.of(),
                    (row, v) -> datafile(row.get("FILE_NO"))));
            default -> List.of();
        };
    }

    private interface Body {
        String apply(Map<String, String> row, List<String> values);
    }

    private static InstanceAction script(String id, OracleRestoreText label, OracleRestoreText note,
            boolean needsRow, List<OracleRestoreText> fields, Body body) {
        return new InstanceAction(id, label.text(), note.text(), needsRow,
                fields.stream().map(f -> new Field(f.text(), false)).toList(), null, null,
                (row, v) -> List.of(AdminStatement.of(body.apply(row, v))), true);
    }

    private static InstanceAction create(OraclePlugin plugin, String id, OracleRestoreText label,
            OracleRestoreText note, String suffix) {
        return new InstanceAction(id, label.text(), note.text(), false,
                List.of(new Field(POINT_NAME.text(), false)), null, null,
                (row, v) -> List.of(AdminStatement.of("CREATE RESTORE POINT "
                        + plugin.quoteIdentifier(value(v.get(0))) + suffix + ";")));
    }

    static String value(String text) {
        String v = text == null ? "" : text.strip();
        if (v.isEmpty() || v.contains("'") || v.contains("\"") || v.contains("\n")) {
            throw new ExplainedArgumentException(BAD_VALUE.text());
        }
        return v;
    }

    static LocalDateTime time(String text) {
        try {
            return LocalDateTime.parse(text.strip(), TIME_FORMAT);
        } catch (DateTimeParseException e) {
            throw new ExplainedArgumentException(BAD_TIME.text());
        }
    }

    private static String scn(String text) {
        if (!text.strip().matches("[0-9]{1,19}")) {
            throw new ExplainedArgumentException(BAD_VALUE.text());
        }
        return text.strip();
    }

    private static void requireBackup(Map<String, String> row) {
        if (row.getOrDefault("FIRST_BACKUP", "").isEmpty()) {
            throw new ExplainedArgumentException(NO_BACKUP.text());
        }
    }

    /** L'SCN, solo se sta dopo il primo backup completo e non oltre l'attuale. */
    static void requireScn(String scn, String first, String last) {
        if (first == null || first.isEmpty()) {
            throw new ExplainedArgumentException(NO_BACKUP.text());
        }
        java.math.BigInteger at = new java.math.BigInteger(scn);
        if (at.compareTo(new java.math.BigInteger(first)) < 0
                || last != null && !last.isEmpty() && at.compareTo(new java.math.BigInteger(last)) > 0) {
            throw new ExplainedArgumentException(Explanation.of(SCN_NOT_COVERED, first, last == null ? "-" : last));
        }
    }

    /** Lo script comincia con comandi di RMAN. */
    static boolean runsWithRman(String script) {
        return script.matches("(?s)(CONNECT AUXILIARY|SHUTDOWN|RESTORE|RECOVER|ALTER PLUGGABLE|RUN \\{).*");
    }

    private static final java.util.regex.Pattern UNTIL = java.util.regex.Pattern.compile(
            "UNTIL (?:TIME \"TO_DATE\\('([0-9 :-]+)'|SCN ([0-9]+)|RESTORE POINT \"([^\"']+)\")");

    /** Gli oggetti con DDL o DML dopo l'istante dello script: ciò che il ripristino perde. */
    static java.util.Optional<String> lossQuery(String script) {
        var m = UNTIL.matcher(script);
        if (!m.find() || script.contains("DUPLICATE ")) {
            return java.util.Optional.empty();
        }
        String at = m.group(1) != null ? "TO_DATE('" + m.group(1) + "', " + FORMAT + ")"
                : m.group(2) != null ? "SCN_TO_TIMESTAMP(" + m.group(2) + ")"
                : "(SELECT time FROM v$restore_point WHERE name = '" + m.group(3) + "')";
        var pdb = java.util.regex.Pattern.compile("RESTORE PLUGGABLE DATABASE \"([^\"']+)\"").matcher(script);
        var space = java.util.regex.Pattern.compile("RECOVER TABLESPACE \"([^\"']+)\"").matcher(script);
        boolean inPdb = pdb.find();
        String prefix = inPdb ? "cdb_" : "dba_";
        String scope = inPdb ? " AND con_id = (SELECT con_id FROM v$pdbs WHERE name = '" + pdb.group(1) + "')" : "";
        String users = " NOT IN (SELECT username FROM dba_users WHERE oracle_maintained = 'Y')";
        String in = space.find() ? " AND (%s, %s) IN (SELECT owner, segment_name FROM dba_segments "
                + "WHERE tablespace_name = '" + space.group(1) + "')" : "";
        return java.util.Optional.of("SELECT owner, object_name AS name, object_type AS kind, "
                + "TO_CHAR(last_ddl_time, " + FORMAT + ") AS changed FROM " + prefix + "objects "
                + "WHERE last_ddl_time > " + at + " AND owner" + users + scope
                + in.formatted("owner", "object_name")
                + " UNION ALL SELECT table_owner, table_name, 'DML', TO_CHAR(timestamp, " + FORMAT + ") FROM "
                + prefix + "tab_modifications WHERE timestamp > " + at + " AND table_owner" + users + scope
                + in.formatted("table_owner", "table_name") + " ORDER BY 4 DESC");
    }

    /** L'istante, solo se sta fra il primo backup completo e l'ultimo redo. */
    static LocalDateTime covered(Map<String, String> row, String text) {
        requireBackup(row);
        LocalDateTime at = time(text);
        LocalDateTime from = time(row.get("FIRST_BACKUP"));
        LocalDateTime to = time(row.get("LAST_REDO"));
        if (at.isBefore(from) || at.isAfter(to)) {
            throw new ExplainedArgumentException(
                    Explanation.of(NOT_COVERED, row.get("FIRST_BACKUP"), row.get("LAST_REDO")));
        }
        return at;
    }

    static String until(LocalDateTime at) {
        return "TIME \"TO_DATE('" + TIME_FORMAT.format(at) + "', " + FORMAT + ")\"";
    }

    static String database(String until) {
        return "SHUTDOWN IMMEDIATE;\nSTARTUP MOUNT;\nRUN {\n  SET UNTIL " + until + ";\n"
                + "  RESTORE DATABASE VALIDATE;\n  RESTORE DATABASE;\n  RECOVER DATABASE;\n}\n"
                + "ALTER DATABASE OPEN RESETLOGS;";
    }

    static String duplicate(String name, String folder, LocalDateTime at, String auxiliary) {
        return "CONNECT AUXILIARY /@" + auxiliary + ";\nRUN {\n  SET UNTIL " + until(at) + ";\n"
                + "  SET NEWNAME FOR DATABASE TO '" + folder.replaceAll("/+$", "") + "/%b';\n"
                + "  DUPLICATE TARGET DATABASE TO " + name + ";\n}";
    }

    static String tablespace(String name, LocalDateTime at, String auxiliary) {
        return "RECOVER TABLESPACE " + name + "\n  UNTIL " + until(at) + "\n  AUXILIARY DESTINATION '"
                + auxiliary + "';\nSQL 'ALTER TABLESPACE " + name + " ONLINE';";
    }

    static String pluggable(String name, LocalDateTime at) {
        return "ALTER PLUGGABLE DATABASE " + name + " CLOSE IMMEDIATE;\nRUN {\n  SET UNTIL " + until(at) + ";\n"
                + "  RESTORE PLUGGABLE DATABASE " + name + " VALIDATE;\n  RESTORE PLUGGABLE DATABASE " + name
                + ";\n  RECOVER PLUGGABLE DATABASE " + name + ";\n}\nALTER PLUGGABLE DATABASE " + name
                + " OPEN RESETLOGS;";
    }

    static String datafile(String number) {
        String n = scn(number);
        return "RESTORE DATAFILE " + n + " VALIDATE;\nSQL 'ALTER DATABASE DATAFILE " + n + " OFFLINE';\n"
                + "RESTORE DATAFILE " + n + ";\nRECOVER DATAFILE " + n + ";\nSQL 'ALTER DATABASE DATAFILE " + n
                + " ONLINE';";
    }
}
