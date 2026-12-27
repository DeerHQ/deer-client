package deer.client.analysis.growth;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;

/**
 * Legge righe stimate e spazio delle tabelle dell'utente dai metadati del
 * database, senza contare le righe: con {@link DatabasePlugin#tableStatsQuery()}
 * se il plugin ce l'ha, altrimenti tabella per tabella con le stime del
 * plugin. Solo per i database su file locali, dove contare costa poco, le
 * righe senza stima si contano.
 */
public final class TableStats {
    /** Tabelle massime lette tabella per tabella. */
    static final int MAX_TABLES = 2_000;

    private TableStats() {}

    /** Le statistiche delle tabelle, sulla connessione dei metadati della sessione. */
    public static CompletableFuture<List<TableStat>> collect(DatabaseSession session) {
        try {
            return session.metadata().read((MetadataService.ConnectionWork<List<TableStat>>) TableStats::collect);
        } catch (deer.client.db.DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** Le statistiche delle tabelle, con una connessione già aperta. */
    public static List<TableStat> collect(Connection connection, DatabasePlugin plugin) throws SQLException {
        Optional<String> query = plugin.tableStatsQuery();
        if (query.isPresent()) {
            List<TableStat> out = new ArrayList<>();
            try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(query.get())) {
                while (rs.next()) {
                    String table = rs.getString(2);
                    if (table != null) {
                        out.add(new TableStat(rs.getString(1), table, number(rs.getString(3)),
                                number(rs.getString(4))));
                    }
                }
            }
            return out;
        }
        List<MetaNode> tables = tables(connection, plugin);
        List<TableStat> out = new ArrayList<>();
        for (MetaNode t : tables) {
            long rows = -1;
            OptionalLong estimate = plugin.estimateTableRows(connection, t);
            if (estimate.isPresent()) {
                rows = estimate.getAsLong();
            } else if (plugin.fileBased()) {
                rows = count(connection, plugin, t);
            }
            long bytes;
            try {
                bytes = plugin.tableSize(connection, t).orElse(-1L);
            } catch (SQLException e) {
                bytes = -1;
            }
            out.add(new TableStat(t.schema(), t.name(), rows, bytes));
        }
        return out;
    }

    /** Le tabelle dell'utente, senza quelle degli schemi di sistema. */
    static List<MetaNode> tables(Connection connection, DatabasePlugin plugin) throws SQLException {
        List<MetaNode> out = new ArrayList<>();
        DatabaseMetaData md = connection.getMetaData();
        String catalog = plugin.usesCatalogs() ? connection.getCatalog() : null;
        try (ResultSet rs = md.getTables(catalog, null, "%", new String[] {"TABLE"})) {
            while (rs.next() && out.size() < MAX_TABLES) {
                String schema = rs.getString("TABLE_SCHEM");
                String name = rs.getString("TABLE_NAME");
                if (name == null || schema != null && plugin.isSystemSchema(schema)) {
                    continue;
                }
                out.add(new MetaNode(MetaKind.TABLE, name, rs.getString("TABLE_CAT"), schema, null, null, "", false));
            }
        }
        return out;
    }

    private static long count(Connection connection, DatabasePlugin plugin, MetaNode table) {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery(plugin.countQuery(table, ""))) {
            return rs.next() ? rs.getLong(1) : -1;
        } catch (SQLException e) {
            return -1;
        }
    }

    /** Un numero letto come testo; -1 se manca o non è un numero. */
    static long number(String text) {
        if (text == null || text.isBlank()) {
            return -1;
        }
        try {
            return new BigDecimal(text.strip()).longValue();
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
