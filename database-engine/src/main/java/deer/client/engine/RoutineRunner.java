package deer.client.engine;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import deer.client.db.ServerMessage;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Esegue una routine e raccoglie insieme uscite, cursori e messaggi. Vuole una
 * sessione sua: conferma o annulla tutta la transazione.
 */
public final class RoutineRunner {
    /** Righe lette al massimo da ogni risultato. */
    public static final int MAX_ROWS = 10_000;

    private RoutineRunner() {}

    /** Un risultato: {@code values} è vero per i valori in uscita e di ritorno. */
    public record Table(boolean values, List<ColumnInfo> columns, List<List<Object>> rows, boolean truncated) {}

    /** Ciò che la routine ha dato. */
    public record Outcome(List<Table> tables, List<ServerMessage> messages) {}

    /** Le versioni della routine del nodo. */
    public static CompletableFuture<List<Routines.Routine>> describe(DatabaseSession session, MetaNode node) {
        Routines routines = session.plugin().routines().orElseThrow();
        return session.onConnection(c -> routines.describe(c, node));
    }

    /**
     * Esegue la chiamata. Una routine può scrivere: valgono sola lettura e
     * conferma degli ambienti protetti.
     *
     * @param trial vero per annullare tutto alla fine («Prova senza salvare»)
     */
    public static CompletableFuture<Outcome> run(DatabaseSession session, Routines.Call call,
            ExecutionOptions options, boolean trial) {
        try {
            session.checkRoutine(options);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        DatabasePlugin plugin = session.plugin();
        return session.onConnection(c -> {
            boolean auto = c.getAutoCommit();
            // I cursori restituiti per nome vivono solo dentro la transazione.
            if (auto && (trial || call.fetchCursor() != null)) {
                c.setAutoCommit(false);
            }
            boolean done = false;
            try {
                Outcome outcome = execute(session, plugin, c, call);
                if (!trial && !c.getAutoCommit()) {
                    c.commit();
                }
                done = true;
                return outcome;
            } finally {
                session.running(null);
                if (!c.getAutoCommit()) {
                    if (trial || !done) {
                        c.rollback();
                    }
                    if (auto) {
                        c.setAutoCommit(true);
                    }
                }
            }
        });
    }

    private static Outcome execute(DatabaseSession session, DatabasePlugin plugin, Connection c,
            Routines.Call call) throws SQLException {
        plugin.enableServerOutput(c);
        List<Table> tables = new ArrayList<>();
        List<ServerMessage> messages = new ArrayList<>();
        for (String sql : call.setup()) {
            try (Statement st = c.createStatement()) {
                st.execute(sql);
            }
        }
        if (call.outs().isEmpty()) {
            try (Statement st = c.createStatement()) {
                session.running(st);
                collect(plugin, st, st.execute(call.call()), tables);
                messages.addAll(plugin.serverOutput(c, st));
            }
        } else {
            try (CallableStatement st = c.prepareCall(call.call())) {
                session.running(st);
                for (int i = 0; i < call.outs().size(); i++) {
                    st.registerOutParameter(i + 1, call.outs().get(i).jdbcType());
                }
                collect(plugin, st, st.execute(), tables);
                List<ColumnInfo> columns = new ArrayList<>();
                List<Object> row = new ArrayList<>();
                List<Table> cursors = new ArrayList<>();
                for (int i = 0; i < call.outs().size(); i++) {
                    Routines.Out out = call.outs().get(i);
                    if (out.cursor()) {
                        try (ResultSet rs = (ResultSet) st.getObject(i + 1)) {
                            if (rs != null) {
                                cursors.add(read(plugin, rs, false));
                            }
                        }
                    } else {
                        columns.add(new ColumnInfo(out.name(), "", plugin.standardType(out.jdbcType())));
                        row.add(out.jdbcType() == java.sql.Types.CLOB ? st.getString(i + 1) : st.getObject(i + 1));
                    }
                }
                if (!columns.isEmpty()) {
                    tables.add(new Table(true, columns, List.of(row), false));
                }
                tables.addAll(cursors);
                messages.addAll(plugin.serverOutput(c, st));
            }
        }
        if (call.query() != null) {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(call.query())) {
                tables.add(read(plugin, rs, true));
            }
        }
        if (call.fetchCursor() != null) {
            fetchCursors(session, plugin, c, call, tables);
        }
        return new Outcome(List.copyOf(tables), List.copyOf(messages));
    }

    private static void fetchCursors(DatabaseSession session, DatabasePlugin plugin, Connection c,
            Routines.Call call, List<Table> tables) throws SQLException {
        List<String> names = new ArrayList<>();
        for (Table t : tables) {
            for (int i = 0; i < t.columns().size(); i++) {
                if (t.columns().get(i).typeName().equalsIgnoreCase("refcursor")) {
                    for (List<Object> row : t.rows()) {
                        if (row.get(i) != null) {
                            names.add(row.get(i).toString());
                        }
                    }
                }
            }
        }
        for (String name : names) {
            try (Statement st = c.createStatement()) {
                session.running(st);
                try (ResultSet rs = st.executeQuery(call.fetchCursor().apply(name))) {
                    tables.add(read(plugin, rs, false));
                }
            }
        }
    }

    private static void collect(DatabasePlugin plugin, Statement st, boolean rows, List<Table> tables)
            throws SQLException {
        while (true) {
            if (rows) {
                try (ResultSet rs = st.getResultSet()) {
                    tables.add(read(plugin, rs, false));
                }
            } else if (st.getUpdateCount() == -1) {
                return;
            }
            rows = st.getMoreResults();
        }
    }

    private static Table read(DatabasePlugin plugin, ResultSet rs, boolean values) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        List<ColumnInfo> columns = new ArrayList<>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            columns.add(new ColumnInfo(md.getColumnLabel(i), md.getColumnTypeName(i),
                    plugin.standardType(md.getColumnType(i))));
        }
        List<List<Object>> rows = new ArrayList<>();
        while (rs.next()) {
            if (rows.size() >= MAX_ROWS) {
                return new Table(values, columns, rows, true);
            }
            List<Object> row = new ArrayList<>(columns.size());
            for (int i = 0; i < columns.size(); i++) {
                row.add(ValueFormatter.read(rs, i + 1, ServerTemporal.readType(columns.get(i), plugin), false, null,
                        plugin));
            }
            rows.add(row);
        }
        return new Table(values, columns, rows, false);
    }
}
