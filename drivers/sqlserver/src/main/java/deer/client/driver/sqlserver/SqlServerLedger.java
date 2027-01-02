package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.MetaNode;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerProcedure;
import deer.client.db.admin.ToolArea;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** Tabelle ledger: elenco, creazione, storia, digest e verifica. */
final class SqlServerLedger {
    private SqlServerLedger() {}

    /** Le opzioni {@code WITH} di una tabella ledger, o {@code null}. */
    static String clause(Connection connection, String sys, String object) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM " + sys
                + ".tables WHERE object_id = OBJECT_ID(?)")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                // Prima del 2022 la colonna non c'è: si chiede alla riga, non alla query.
                if (!rs.next() || !SqlServerTables.flag(rs, "ledger_type")) {
                    return null;
                }
                return switch (rs.getInt("ledger_type")) {
                    case 2 -> "SYSTEM_VERSIONING = ON, LEDGER = ON";
                    case 3 -> "LEDGER = ON (APPEND_ONLY = ON)";
                    default -> null;
                };
            }
        }
    }

    /** Le colonne che il ledger aggiunge da sé. */
    static boolean ledgerColumn(String name) {
        return name.startsWith("ledger_")
                && (name.endsWith("_transaction_id") || name.endsWith("_sequence_number"));
    }

    /** Segna nell'albero le tabelle ledger dello schema. */
    static List<MetaNode> annotate(Connection connection, String schema, List<MetaNode> nodes) {
        Map<String, String> found = new java.util.HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT name, ledger_type FROM sys.tables "
                + "WHERE ledger_type IN (2, 3) AND schema_id = SCHEMA_ID(?)")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    found.put(rs.getString(1), rs.getInt(2) == 2 ? "ledger" : "ledger append-only");
                }
            }
        } catch (SQLException e) {
            // Un server senza ledger non ha la colonna: l'albero resta com'è.
            return nodes;
        }
        return SqlServerLedger.mark(nodes, found);
    }

    private static List<MetaNode> mark(List<MetaNode> nodes, Map<String, String> notes) {
        return nodes.stream().map(n -> !notes.containsKey(n.name()) ? n : new MetaNode(n.kind(), n.name(),
                n.catalog(), n.schema(), n.table(), n.folderOf(), n.detail() == null || n.detail().isEmpty()
                        ? notes.get(n.name()) : notes.get(n.name()) + " · " + n.detail(), n.leaf(),
                n.parentSchema())).toList();
    }

    static ToolArea area() {
        return new ToolArea("ledger", LEDGER.text(), List.of(
                view("ledger.tables", LEDGER_TABLES, LEDGER_HELP, "SELECT SCHEMA_NAME(t.schema_id) AS SCHEMA_NAME, "
                        + "t.name AS TABLE_NAME, t.ledger_type_desc AS LEDGER_TYPE, "
                        + "OBJECT_NAME(t.ledger_view_id) AS LEDGER_VIEW, OBJECT_NAME(t.history_table_id) AS HISTORY_TABLE "
                        + "FROM sys.tables t WHERE t.ledger_type IN (2, 3) ORDER BY 1, 2")), List.of(digest(), verify()));
    }

    private static ServerProcedure digest() {
        return new ServerProcedure("ledger.digest", LEDGER_DIGEST.text(), LEDGER_DIGEST_NOTE.text(),
                List.of(LEDGER_SERVER.text()), List.of(), v -> List.of(new ServerProcedure.Step(0,
                        LEDGER_DIGEST.text(), ServerProcedure.Kind.READ,
                        "EXEC sys.sp_generate_database_ledger_digest;", "", "")));
    }

    private static ServerProcedure verify() {
        return new ServerProcedure("ledger.verify", LEDGER_VERIFY.text(), LEDGER_VERIFY_NOTE.text(),
                List.of(LEDGER_SERVER.text()), List.of(new InstanceAction.Field(LEDGER_DIGEST_TEXT.text(), false)),
                v -> List.of(
                        new ServerProcedure.Step(0, LEDGER_SNAPSHOT.text(), ServerProcedure.Kind.CHECK,
                                "SELECT 'ALLOW_SNAPSHOT_ISOLATION' AS MISSING FROM sys.databases "
                                        + "WHERE database_id = DB_ID() AND snapshot_isolation_state <> 1", "", ""),
                        new ServerProcedure.Step(0, LEDGER_VERIFY.text(), ServerProcedure.Kind.RUN,
                                "EXEC sys.sp_verify_database_ledger N'" + v.get(0).replace("'", "''") + "';", "",
                                "")));
    }

    static List<InstanceAction> actions(SqlServerPlugin plugin) {
        return List.of(
                change("ledger.updatable", LEDGER_NEW_UPDATABLE, LEDGER_CREATE_NOTE, false, null, (r, v) -> List.of(
                        create(plugin, v, "SYSTEM_VERSIONING = ON, LEDGER = ON")), SCHEMA, TABLE, LEDGER_COLUMNS),
                change("ledger.append", LEDGER_NEW_APPEND, LEDGER_CREATE_NOTE, false, null, (r, v) -> List.of(
                        create(plugin, v, "LEDGER = ON (APPEND_ONLY = ON)")), SCHEMA, TABLE, LEDGER_COLUMNS),
                query("ledger.history", LEDGER_HISTORY, true, (r, v) -> "SELECT v.*, x.commit_time, x.principal_name\n"
                        + "FROM " + plugin.quoteIdentifier(r.get("SCHEMA_NAME")) + "."
                        + plugin.quoteIdentifier(r.get("LEDGER_VIEW")) + " v\nJOIN sys.database_ledger_transactions x "
                        + "ON x.transaction_id = v.ledger_transaction_id\nORDER BY v.ledger_transaction_id;"));
    }

    private static String create(SqlServerPlugin plugin, List<String> values, String options) {
        return "CREATE TABLE " + plugin.quoteIdentifier(values.get(0)) + "." + plugin.quoteIdentifier(values.get(1))
                + " (" + values.get(2) + ") WITH (" + options + ");";
    }
}
