package deer.client.driver.oracle;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Recovery;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Flashback e cestino di Oracle. */
final class OracleRecovery implements Recovery {

    @Override
    public Table table(Connection connection, DatabasePlugin plugin, MetaNode node) throws SQLException {
        List<String> columns = strings(connection, "SELECT column_name FROM all_tab_cols WHERE owner = ? "
                + "AND table_name = ? AND hidden_column = 'NO' AND virtual_column = 'NO' ORDER BY column_id",
                node.schema(), node.name());
        ZoneOffset offset = ZoneOffset.of(strings(connection, "SELECT TO_CHAR(SYSTIMESTAMP, 'TZH:TZM') FROM dual")
                .getFirst());
        Long retention = null;
        try {
            List<String> value = strings(connection, "SELECT value FROM v$parameter WHERE name = 'undo_retention'");
            retention = value.isEmpty() ? null : Long.valueOf(value.getFirst());
        } catch (SQLException e) {
            // Senza il permesso sulle viste v$ il limite non si conosce, e lo si dice.
        }
        return new Table(node, columns, plugin.tableInfo(connection, node).primaryKey(), offset, null, retention,
                null);
    }

    @Override
    public boolean redoSearch() {
        return true;
    }

    /** I log archiviati e in linea che toccano il periodo. */
    static final String REDO_LOGS = "SELECT name, first_time FROM v$archived_log WHERE name IS NOT NULL "
            + "AND standby_dest = 'NO' AND next_time >= %1$s AND first_time <= %2$s "
            + "UNION ALL SELECT MIN(f.member), l.first_time FROM v$log l JOIN v$logfile f ON f.group# = l.group# "
            + "WHERE l.archived = 'NO' AND l.first_time <= %2$s GROUP BY f.group#, l.first_time ORDER BY 2";

    @Override
    public RedoResult redo(Connection connection, RedoFilter filter, int max) throws SQLException {
        String from = timestamp(filter.from(), filter.offset());
        String to = timestamp(filter.to(), filter.offset());
        boolean supplemental = !"NO".equals(strings(connection, "SELECT supplemental_log_data_min FROM v$database")
                .getFirst());
        // Se il log più vecchio rimasto è successivo all'inizio, il periodo non è coperto tutto.
        boolean complete = !"0".equals(strings(connection, "SELECT COUNT(*) FROM (SELECT first_time FROM v$archived_log "
                + "WHERE name IS NOT NULL UNION ALL SELECT first_time FROM v$log) WHERE first_time <= " + from)
                .getFirst());
        List<String> logs = strings(connection, REDO_LOGS.formatted(from, to));
        if (logs.isEmpty()) {
            return new RedoResult(List.of(), supplemental, false, false);
        }
        try (java.sql.CallableStatement add = connection.prepareCall(
                "BEGIN DBMS_LOGMNR.ADD_LOGFILE(logfilename => ?, options => ?); END;")) {
            for (int i = 0; i < logs.size(); i++) {
                add.setString(1, logs.get(i));
                // 1 apre un elenco nuovo, 3 aggiunge.
                add.setInt(2, i == 0 ? 1 : 3);
                add.execute();
            }
        }
        try {
            try (java.sql.Statement st = connection.createStatement()) {
                st.execute("BEGIN DBMS_LOGMNR.START_LOGMNR(starttime => " + from + ", endtime => " + to
                        + ", options => DBMS_LOGMNR.DICT_FROM_ONLINE_CATALOG + DBMS_LOGMNR.COMMITTED_DATA_ONLY); "
                        + "END;");
            }
            return redoRows(connection, filter, max, supplemental, complete);
        } finally {
            try (java.sql.Statement st = connection.createStatement()) {
                st.execute("BEGIN DBMS_LOGMNR.END_LOGMNR; END;");
            }
        }
    }

    private static RedoResult redoRows(Connection connection, RedoFilter filter, int max, boolean supplemental,
            boolean complete) throws SQLException {
        String sql = "SELECT TO_CHAR(timestamp, 'YYYY-MM-DD HH24:MI:SS'), username, operation, sql_redo, sql_undo, "
                + "csf FROM v$logmnr_contents WHERE seg_owner = ? AND table_name = ?"
                + (filter.user().isBlank() ? "" : " AND username = ?");
        List<RedoChange> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, filter.schema());
            ps.setString(2, filter.table());
            if (!filter.user().isBlank()) {
                ps.setString(3, filter.user().strip().toUpperCase(java.util.Locale.ROOT));
            }
            try (ResultSet rs = ps.executeQuery()) {
                StringBuilder redo = new StringBuilder();
                StringBuilder undo = new StringBuilder();
                while (rs.next()) {
                    redo.append(rs.getString(4) == null ? "" : rs.getString(4));
                    undo.append(rs.getString(5) == null ? "" : rs.getString(5));
                    // CSF 1: l'istruzione continua nella riga dopo.
                    if (rs.getInt(6) == 1) {
                        continue;
                    }
                    if (out.size() == max) {
                        return new RedoResult(out, supplemental, complete, true);
                    }
                    out.add(new RedoChange(rs.getString(1), rs.getString(2), rs.getString(3), redo.toString(),
                            undo.toString()));
                    redo.setLength(0);
                    undo.setLength(0);
                }
            }
        }
        return new RedoResult(out, supplemental, complete, false);
    }

    private static List<String> strings(Connection connection, String sql, String... params) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    private static String timestamp(Instant instant, ZoneOffset offset) {
        return "TO_TIMESTAMP('" + Recovery.serverTime(instant, offset) + "', 'YYYY-MM-DD HH24:MI:SS.FF3')";
    }

    private static String point(Table table, Point point) {
        return point.scn() != null ? "SCN " + point.scn()
                : "TIMESTAMP " + timestamp(point.instant(), table.offset());
    }

    @Override
    public String asOfQuery(DatabasePlugin plugin, Table table, Point point) {
        return nowQuery(plugin, table) + " AS OF " + point(table, point);
    }

    @Override
    public String versionsQuery(DatabasePlugin plugin, Table table) {
        return "SELECT VERSIONS_STARTTIME, VERSIONS_ENDTIME, VERSIONS_OPERATION, "
                + Recovery.columnList(plugin, table) + " FROM " + plugin.qualified(table.node())
                + " VERSIONS BETWEEN SCN MINVALUE AND MAXVALUE WHERE " + Recovery.keyCondition(plugin, table)
                + " ORDER BY VERSIONS_STARTSCN NULLS FIRST";
    }

    @Override
    public List<String> templates(DatabasePlugin plugin, Table table, Instant from, Instant to) {
        return List.of(asOfQuery(plugin, table, Point.at(from)),
                "SELECT VERSIONS_STARTTIME, VERSIONS_ENDTIME, VERSIONS_OPERATION, "
                        + Recovery.columnList(plugin, table) + " FROM " + plugin.qualified(table.node())
                        + " VERSIONS BETWEEN TIMESTAMP " + timestamp(from, table.offset()) + " AND "
                        + timestamp(to, table.offset()));
    }

    @Override
    public boolean recycleBin() {
        return true;
    }

    @Override
    public List<Dropped> dropped(Connection connection, String schema) throws SQLException {
        boolean own = schema.equals(strings(connection, "SELECT USER FROM dual").getFirst());
        String bin = own ? "user_recyclebin" : "dba_recyclebin";
        String where = own ? "" : " AND r.owner = ?";
        String[] params = own ? new String[0] : new String[] {schema};
        String sql = "SELECT r.object_name, r.original_name, r.droptime, r.space * (SELECT t.block_size FROM "
                + (own ? "user_tablespaces" : "dba_tablespaces") + " t WHERE t.tablespace_name = r.ts_name), "
                + "r.can_undrop, r.base_object FROM " + bin + " r WHERE r.type = 'TABLE'" + where
                + " ORDER BY r.droptime DESC";
        List<Dropped> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            if (!own) {
                ps.setString(1, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    long bytes = rs.getLong(4);
                    Long space = rs.wasNull() ? null : bytes;
                    out.add(new Dropped(schema, name, rs.getString(2), rs.getString(3), space,
                            "YES".equals(rs.getString(5)), indexes(connection, bin, where, params, rs.getString(6)),
                            strings(connection, "SELECT constraint_name FROM all_constraints WHERE owner = ? "
                                    + "AND table_name = ? ORDER BY constraint_name", schema, name).stream()
                                    .map(c -> new Kept(c, "")).toList()));
                }
            }
        }
        return out;
    }

    private static List<Kept> indexes(Connection connection, String bin, String where, String[] params, String base)
            throws SQLException {
        List<Kept> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT r.object_name, r.original_name FROM " + bin
                + " r WHERE r.type = 'INDEX'" + where + " AND r.base_object = ? ORDER BY r.original_name")) {
            int i = 1;
            for (String p : params) {
                ps.setString(i++, p);
            }
            ps.setString(i, base);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Kept(rs.getString(1), rs.getString(2)));
                }
            }
        }
        return out;
    }

    private static String inSchema(DatabasePlugin plugin, String schema, String name) {
        return plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(name);
    }

    @Override
    public List<String> restore(DatabasePlugin plugin, Dropped dropped, String newName) {
        List<String> out = new ArrayList<>();
        out.add("FLASHBACK TABLE " + inSchema(plugin, dropped.schema(), dropped.name()) + " TO BEFORE DROP"
                + (newName.isBlank() ? "" : " RENAME TO " + plugin.quoteIdentifier(newName)));
        // Con un nome nuovo la vecchia tabella può esserci ancora, con i suoi indici: i nomi non si toccano.
        if (newName.isBlank()) {
            for (Kept index : dropped.indexes()) {
                // L'indice di un vincolo ha un nome dato dal server (SYS_): quello non si ridà.
                if (!index.original().startsWith("SYS_")) {
                    out.add("ALTER INDEX " + inSchema(plugin, dropped.schema(), index.name()) + " RENAME TO "
                            + plugin.quoteIdentifier(index.original()));
                }
            }
        }
        return out;
    }

    @Override
    public String purge(DatabasePlugin plugin, Dropped dropped) {
        return "PURGE TABLE " + inSchema(plugin, dropped.schema(), dropped.name());
    }

    @Override
    public Rewind rewindCheck(Connection connection, MetaNode node) throws SQLException {
        List<Requirement> missing = new ArrayList<>();
        try {
            if (strings(connection, "SELECT value FROM v$option WHERE parameter = 'Flashback Table'")
                    .contains("FALSE")) {
                missing.add(Requirement.EDITION);
            }
        } catch (SQLException e) {
            // Senza il permesso sulle viste v$ l'edizione la controlla il server all'esecuzione.
        }
        if (!strings(connection, "SELECT row_movement FROM all_tables WHERE owner = ? AND table_name = ?",
                node.schema(), node.name()).contains("ENABLED")) {
            missing.add(Requirement.ROW_MOVEMENT);
        }
        List<String> triggers = strings(connection, "SELECT trigger_name FROM all_triggers WHERE table_owner = ? "
                + "AND table_name = ? AND status = 'ENABLED' ORDER BY trigger_name", node.schema(), node.name());
        List<String> keys = strings(connection, "SELECT table_name || '.' || constraint_name FROM all_constraints "
                + "WHERE constraint_type = 'R' AND ((owner = ? AND table_name = ?) OR (r_owner, r_constraint_name) IN "
                + "(SELECT owner, constraint_name FROM all_constraints WHERE owner = ? AND table_name = ?)) "
                + "ORDER BY 1", node.schema(), node.name(), node.schema(), node.name());
        return new Rewind(missing, triggers, keys);
    }

    @Override
    public String rewind(DatabasePlugin plugin, Table table, Point point) {
        return "FLASHBACK TABLE " + plugin.qualified(table.node()) + " TO " + point(table, point);
    }
}
