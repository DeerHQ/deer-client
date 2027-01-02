package deer.client.driver.oracle;

import deer.client.core.Explanation;
import deer.client.db.RoutineProfiler;
import deer.client.db.debug.RoutineDebugger.Check;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code DBMS_PROFILER} per le righe, {@code DBMS_HPROF} per le chiamate, utPLSQL per le suite già presenti. */
final class OracleProfiler implements RoutineProfiler {
    private static final Pattern COUNTS =
            Pattern.compile("(\\d+) tests?, (\\d+) failed, (\\d+) errored, (\\d+) disabled");
    private static final int MAX_DEPTH = 20;

    private static String user(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT USER FROM dual")) {
            rs.next();
            return rs.getString(1);
        }
    }

    /** Vero se il nome si vede: tabella, package o sinonimo a cui si ha accesso. */
    private static boolean visible(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM all_objects WHERE object_name = ? "
                + "AND owner IN (USER, 'SYS', 'PUBLIC') AND object_type IN ('TABLE', 'VIEW', 'PACKAGE', 'SYNONYM')")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    @Override
    public Check checkLines(Connection c) throws SQLException {
        List<Explanation> missing = new ArrayList<>();
        List<String> script = new ArrayList<>();
        if (!visible(c, "DBMS_PROFILER")) {
            missing.add(OracleText.PROFILE_PACKAGE.text());
            script.add("GRANT EXECUTE ON SYS.DBMS_PROFILER TO \"" + user(c) + "\";");
        }
        if (!visible(c, "PLSQL_PROFILER_DATA")) {
            missing.add(OracleText.PROFILE_TABLES.text());
            script.add("-- come " + user(c) + ":\n@?/rdbms/admin/proftab.sql");
        }
        return new Check(List.copyOf(missing), String.join("\n", script));
    }

    @Override
    public Check checkCalls(Connection c) throws SQLException {
        List<Explanation> missing = new ArrayList<>();
        List<String> script = new ArrayList<>();
        if (!visible(c, "DBMS_HPROF")) {
            missing.add(OracleText.HPROF_PACKAGE.text());
            script.add("GRANT EXECUTE ON SYS.DBMS_HPROF TO \"" + user(c) + "\";");
        }
        if (!visible(c, "DBMSHP_FUNCTION_INFO")) {
            missing.add(OracleText.HPROF_TABLES.text());
            script.add("-- come " + user(c) + ":\nEXEC DBMS_HPROF.create_tables");
        }
        return new Check(List.copyOf(missing), String.join("\n", script));
    }

    @Override
    public Check checkSuites(Connection c) throws SQLException {
        if (visible(c, "UT")) {
            return Check.OK;
        }
        return new Check(List.of(OracleText.UTPLSQL_MISSING.text()),
                "-- https://www.utplsql.org : installazione a cura di chi amministra, poi i sinonimi pubblici e\n"
                        + "-- GRANT EXECUTE sui suoi oggetti a \"" + user(c) + "\"");
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    @Override
    public List<Line> lines(Connection c, Body body) throws SQLException {
        int run;
        try (CallableStatement cs = c.prepareCall(
                "BEGIN DBMS_PROFILER.start_profiler(run_comment => 'deer client', run_number => ?); END;")) {
            cs.registerOutParameter(1, Types.INTEGER);
            cs.execute();
            run = cs.getInt(1);
        }
        try {
            body.run();
        } finally {
            // Prima si annulla la chiamata: fermando il profilo i suoi dati vengono confermati.
            c.rollback();
            execute(c, "BEGIN DBMS_PROFILER.stop_profiler; END;");
        }
        c.commit();
        List<Line> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT u.unit_owner || '.' || u.unit_name, d.line#, "
                + "d.total_occur, d.total_time, s.text FROM plsql_profiler_units u "
                + "JOIN plsql_profiler_data d ON d.runid = u.runid AND d.unit_number = u.unit_number "
                + "JOIN all_source s ON s.owner = u.unit_owner AND s.name = u.unit_name AND s.type = u.unit_type "
                + "AND s.line = d.line# WHERE u.runid = ? ORDER BY d.total_time DESC, 1, 2")) {
            ps.setInt(1, run);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Line(rs.getString(1), rs.getInt(2), rs.getLong(3), rs.getLong(4),
                            rs.getString(5).stripTrailing()));
                }
            }
        }
        return out;
    }

    private record Edge(long parent, long child, long calls, long self, long total) {}

    @Override
    public List<CallNode> calls(Connection c, Body body) throws SQLException {
        long trace;
        try (CallableStatement cs = c.prepareCall("BEGIN ? := DBMS_HPROF.start_profiling; END;")) {
            cs.registerOutParameter(1, Types.NUMERIC);
            cs.execute();
            trace = cs.getLong(1);
        }
        try {
            body.run();
        } finally {
            execute(c, "BEGIN DBMS_HPROF.stop_profiling; END;");
            c.rollback();
        }
        long run;
        try (CallableStatement cs = c.prepareCall("BEGIN ? := DBMS_HPROF.analyze(trace_id => ?); END;")) {
            cs.registerOutParameter(1, Types.NUMERIC);
            cs.setLong(2, trace);
            cs.execute();
            run = cs.getLong(1);
        }
        c.commit();
        Map<Long, CallNode> functions = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT symbolid, owner, module, function, calls, "
                + "function_elapsed_time, subtree_elapsed_time FROM dbmshp_function_info WHERE runid = ?")) {
            ps.setLong(1, run);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = java.util.stream.Stream.of(rs.getString(2), rs.getString(3), rs.getString(4))
                            .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.joining("."));
                    functions.put(rs.getLong(1),
                            new CallNode(name, rs.getLong(5), rs.getLong(6), rs.getLong(7), List.of()));
                }
            }
        }
        List<Edge> edges = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT parentsymid, childsymid, calls, "
                + "function_elapsed_time, subtree_elapsed_time FROM dbmshp_parent_child_info WHERE runid = ?")) {
            ps.setLong(1, run);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    edges.add(new Edge(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }
            }
        }
        var children = edges.stream().map(Edge::child).collect(java.util.stream.Collectors.toSet());
        return functions.entrySet().stream().filter(e -> !children.contains(e.getKey()))
                .map(e -> tree(e.getValue(), e.getKey(), functions, edges, new java.util.HashSet<>())).toList();
    }

    /** I figli portano i tempi di quel chiamante; una ricorsione si ferma al nodo già aperto. */
    private static CallNode tree(CallNode node, long id, Map<Long, CallNode> functions, List<Edge> edges,
            java.util.Set<Long> open) {
        List<CallNode> out = new ArrayList<>();
        if (open.size() < MAX_DEPTH && open.add(id)) {
            for (Edge e : edges) {
                CallNode child = functions.get(e.child());
                if (e.parent() == id && child != null) {
                    out.add(tree(new CallNode(child.name(), e.calls(), e.self(), e.total(), List.of()), e.child(),
                            functions, edges, open));
                }
            }
            open.remove(id);
        }
        return new CallNode(node.name(), node.calls(), node.selfMicros(), node.totalMicros(), out);
    }

    @Override
    public List<String> suites(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT DISTINCT USER || '.' || LOWER(name) FROM user_source "
                        + "WHERE type = 'PACKAGE' AND REGEXP_LIKE(text, '^\\s*--\\s*%suite(\\W|$)', 'i') ORDER BY 1")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Override
    public SuiteResult run(Connection c, String suite) throws SQLException {
        StringBuilder report = new StringBuilder();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT column_value FROM TABLE(ut.run(?, ut_documentation_reporter()))")) {
            ps.setString(1, suite);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String line = rs.getString(1);
                    report.append(line == null ? "" : line).append('\n');
                }
            }
        }
        return result(report.toString());
    }

    static SuiteResult result(String report) {
        Matcher m = COUNTS.matcher(report);
        int[] n = new int[4];
        while (m.find()) {
            for (int i = 0; i < 4; i++) {
                n[i] = Integer.parseInt(m.group(i + 1));
            }
        }
        return new SuiteResult(report, n[0], n[1], n[2], n[3]);
    }
}
