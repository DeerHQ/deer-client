package deer.client.driver.sqlserver;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Recovery;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Le tabelle con versioni storiche di SQL Server. I periodi sono sempre in UTC. */
final class SqlServerRecovery implements Recovery {

    @Override
    public Table table(Connection connection, DatabasePlugin plugin, MetaNode node) throws SQLException {
        String sys = (node.catalog() == null || node.catalog().isEmpty() ? ""
                : plugin.quoteIdentifier(node.catalog()) + ".") + "sys";
        String object = plugin.qualified(node);
        List<String> columns = new ArrayList<>();
        String start = "";
        String end = "";
        // sys.columns.*: prima del 2016 le colonne del periodo non ci sono.
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM " + sys
                + ".columns WHERE object_id = OBJECT_ID(?) ORDER BY column_id")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int generated = rs.getInt("generated_always_type");
                    if (generated == 1) {
                        start = rs.getString("name");
                    } else if (generated == 2) {
                        end = rs.getString("name");
                    } else if (!rs.getBoolean("is_computed")
                            && rs.getInt("system_type_id") != 189) {
                        columns.add(rs.getString("name"));
                    }
                }
            }
        }
        boolean active = false;
        boolean history = false;
        String historyTable = "";
        String retention = "";
        try (PreparedStatement ps = connection.prepareStatement("SELECT t.*, s.name AS history_schema, "
                + "h.name AS history_name FROM " + sys + ".tables t LEFT JOIN " + sys
                + ".tables h ON h.object_id = t.history_table_id LEFT JOIN " + sys
                + ".schemas s ON s.schema_id = h.schema_id WHERE t.object_id = OBJECT_ID(?)")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    active = rs.getInt("temporal_type") == 2;
                    history = rs.getInt("temporal_type") == 1;
                    if (rs.getString("history_name") != null) {
                        historyTable = plugin.quoteIdentifier(rs.getString("history_schema")) + "."
                                + plugin.quoteIdentifier(rs.getString("history_name"));
                    }
                    retention = retention(rs);
                }
            }
        }
        Instant earliest = null;
        if (active) {
            try (PreparedStatement ps = connection.prepareStatement("SELECT MIN(" + plugin.quoteIdentifier(start)
                    + ") FROM " + object + " FOR SYSTEM_TIME ALL");
                    ResultSet rs = ps.executeQuery()) {
                LocalDateTime first = rs.next() ? rs.getObject(1, LocalDateTime.class) : null;
                earliest = first == null ? null : first.toInstant(ZoneOffset.UTC);
            }
        }
        return new Table(node, columns, plugin.tableInfo(connection, node).primaryKey(), ZoneOffset.UTC, earliest,
                null, new Versioning(active, historyTable, history, start, end, retention));
    }

    /** La conservazione, dal 2017: «6 MONTH»; vuota se illimitata. */
    private static String retention(ResultSet rs) throws SQLException {
        for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
            if (rs.getMetaData().getColumnLabel(i).equalsIgnoreCase("history_retention_period_unit_desc")) {
                String unit = rs.getString(i);
                return unit == null || unit.equalsIgnoreCase("INFINITE") ? ""
                        : rs.getInt("history_retention_period") + " " + unit;
            }
        }
        return "";
    }

    private static String literal(Instant instant) {
        return "'" + Recovery.serverTime(instant, ZoneOffset.UTC).replace(' ', 'T') + "'";
    }

    @Override
    public String asOfQuery(DatabasePlugin plugin, Table table, Point point) {
        if (point.instant() == null) {
            throw new IllegalArgumentException("SQL Server legge il passato per istante");
        }
        return nowQuery(plugin, table) + " FOR SYSTEM_TIME AS OF " + literal(point.instant());
    }

    @Override
    public String versionsQuery(DatabasePlugin plugin, Table table) {
        Versioning v = table.versioning();
        String start = plugin.quoteIdentifier(v.startColumn());
        String end = plugin.quoteIdentifier(v.endColumn());
        String columns = Recovery.columnList(plugin, table);
        String select = "SELECT " + start + ", " + end + ", " + columns + " FROM ";
        // Non FOR SYSTEM_TIME ALL: scarta le versioni con inizio uguale alla fine, cioè le modifiche
        // cadute nello stesso istante dell'orologio del server. Nella tabella di storia ci sono tutte.
        String source = v.historyTable().isEmpty()
                ? plugin.qualified(table.node()) + " FOR SYSTEM_TIME ALL"
                : plugin.qualified(table.node());
        String rows = select + source;
        if (!v.historyTable().isEmpty()) {
            String catalog = table.node().catalog();
            rows += " UNION ALL " + select + (catalog == null || catalog.isEmpty() ? ""
                    : plugin.quoteIdentifier(catalog) + ".") + v.historyTable();
        }
        return "SELECT " + start + ", " + end + ", NULL, " + columns + " FROM (" + rows + ") AS [v] WHERE "
                + Recovery.keyCondition(plugin, table) + " ORDER BY " + start + ", " + end;
    }

    @Override
    public List<String> templates(DatabasePlugin plugin, Table table, Instant from, Instant to) {
        String select = nowQuery(plugin, table) + " FOR SYSTEM_TIME ";
        return List.of(select + "AS OF " + literal(from),
                select + "FROM " + literal(from) + " TO " + literal(to),
                select + "BETWEEN " + literal(from) + " AND " + literal(to),
                select + "CONTAINED IN (" + literal(from) + ", " + literal(to) + ")");
    }

    @Override
    public boolean versionable() {
        return true;
    }

    @Override
    public List<String> enableVersioning(DatabasePlugin plugin, Table table, int months) {
        String name = plugin.qualified(table.node());
        Versioning v = table.versioning();
        List<String> out = new ArrayList<>();
        if (!v.hasPeriod()) {
            out.add("ALTER TABLE " + name + " ADD "
                    + "[ValidFrom] datetime2 GENERATED ALWAYS AS ROW START HIDDEN NOT NULL DEFAULT SYSUTCDATETIME(), "
                    + "[ValidTo] datetime2 GENERATED ALWAYS AS ROW END HIDDEN NOT NULL "
                    + "DEFAULT CONVERT(datetime2, '9999-12-31 23:59:59.9999999'), "
                    + "PERIOD FOR SYSTEM_TIME ([ValidFrom], [ValidTo])");
        }
        String retention = "HISTORY_RETENTION_PERIOD = " + (months <= 0 ? "INFINITE" : months + " MONTHS");
        String history = v.active() ? ""
                : "HISTORY_TABLE = " + (v.historyTable().isEmpty()
                        ? plugin.quoteIdentifier(table.node().schema()) + "."
                                + plugin.quoteIdentifier(table.node().name() + "_History")
                        : v.historyTable()) + ", ";
        out.add("ALTER TABLE " + name + " SET (SYSTEM_VERSIONING = ON (" + history + retention + "))");
        return out;
    }

    @Override
    public String disableVersioning(DatabasePlugin plugin, Table table) {
        return "ALTER TABLE " + plugin.qualified(table.node()) + " SET (SYSTEM_VERSIONING = OFF)";
    }
}
