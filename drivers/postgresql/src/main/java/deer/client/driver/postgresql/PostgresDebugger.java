package deer.client.driver.postgresql;

import deer.client.core.Explanation;
import deer.client.db.MetaNode;
import deer.client.db.debug.DebugSession;
import deer.client.db.debug.RoutineDebugger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Il debug di PL/pgSQL con l'estensione pldbgapi (pldebugger). */
final class PostgresDebugger implements RoutineDebugger {
    /** La riga con cui {@code pg_get_functiondef} apre il corpo: la riga 1 di prosrc è il suo resto. */
    private static final Pattern BODY = Pattern.compile("^\\s*AS \\$(function|procedure)\\w*\\$");

    @Override
    public List<Target> targets(Connection control, MetaNode routine) throws SQLException {
        String sql = "SELECT p.oid::text, p.oid::regprocedure::text, quote_ident(n.nspname) || '.' || quote_ident(p.proname), "
                + "p.prokind, pg_get_function_identity_arguments(p.oid) FROM pg_proc p "
                + "JOIN pg_namespace n ON n.oid = p.pronamespace "
                + "WHERE n.nspname = ? AND p.proname = ? AND p.prokind <> 'a' ORDER BY p.oid";
        List<Target> out = new ArrayList<>();
        try (PreparedStatement ps = control.prepareStatement(sql)) {
            ps.setString(1, routine.schema() == null ? "public" : routine.schema());
            ps.setString(2, routine.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Target(rs.getString(1), rs.getString(2),
                            callTemplate(rs.getString(3), "p".equals(rs.getString(4)), rs.getString(5))));
                }
            }
        }
        return out;
    }

    static String callTemplate(String name, boolean procedure, String arguments) {
        String values = arguments == null || arguments.isBlank() ? ""
                : "NULL /* " + arguments.replace("*/", "* /") + " */";
        return (procedure ? "CALL " : "SELECT * FROM ") + name + "(" + values + ")";
    }

    @Override
    public Check check(Connection control, String routineId) throws SQLException {
        List<Explanation> missing = new ArrayList<>();
        List<String> commands = new ArrayList<>();
        String preload = null;
        try {
            preload = one(control, "SELECT current_setting('shared_preload_libraries')");
        } catch (SQLException e) {
            // Senza pg_read_all_settings non si legge: lo dirà l'avvio.
            if (!control.getAutoCommit()) {
                control.rollback();
            }
        }
        if (preload != null && !preload.contains("plugin_debugger")) {
            missing.add(Explanation.of(PgText.DEBUG_PRELOAD));
            commands.add("-- postgresql.conf: shared_preload_libraries = '"
                    + (preload.isBlank() ? "" : preload + ",") + "plugin_debugger'");
        }
        if (one(control, "SELECT 1 FROM pg_extension WHERE extname = 'pldbgapi'") == null) {
            if (one(control, "SELECT 1 FROM pg_available_extensions WHERE name = 'pldbgapi'") == null) {
                missing.add(Explanation.of(PgText.DEBUG_PACKAGE));
                commands.add("-- apt install postgresql-NN-pldebugger");
            } else {
                missing.add(Explanation.of(PgText.DEBUG_EXTENSION));
            }
            commands.add("CREATE EXTENSION pldbgapi;");
        }
        String sql = "SELECT l.lanname, current_setting('is_superuser') = 'on' OR pg_has_role(p.proowner, 'USAGE'), "
                + "p.oid::regprocedure::text, quote_ident(current_user), p.prokind "
                + "FROM pg_proc p JOIN pg_language l ON l.oid = p.prolang WHERE p.oid = ?::oid";
        try (PreparedStatement ps = control.prepareStatement(sql)) {
            ps.setString(1, routineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    if (!"plpgsql".equals(rs.getString(1))) {
                        missing.add(Explanation.of(PgText.DEBUG_LANGUAGE));
                    }
                    if (!rs.getBoolean(2)) {
                        missing.add(Explanation.of(PgText.DEBUG_PERMISSION));
                        commands.add("ALTER " + ("p".equals(rs.getString(5)) ? "PROCEDURE " : "FUNCTION ")
                                + rs.getString(3) + " OWNER TO " + rs.getString(4) + ";");
                    }
                }
            }
        }
        return new Check(List.copyOf(missing), String.join("\n", commands));
    }

    private static String one(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    @Override
    public List<Integer> bodyStarts(String sourceText) {
        List<Integer> out = new ArrayList<>();
        String[] lines = sourceText.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (BODY.matcher(lines[i]).find()) {
                out.add(i);
            }
        }
        return out;
    }

    @Override
    public List<Explanation> notRolledBack() {
        return List.of(Explanation.of(PgText.DEBUG_KEEP_SEQUENCES), Explanation.of(PgText.DEBUG_KEEP_EXTERNAL),
                Explanation.of(PgText.DEBUG_KEEP_FILES), Explanation.of(PgText.DEBUG_KEEP_LOG));
    }

    @Override
    public DebugSession open(Connection control, Connection target, String routineId) throws SQLException {
        control.setAutoCommit(true);
        // Se il client sparisce, il server chiude le due sessioni entro i 30 secondi.
        for (Connection c : List.of(control, target)) {
            try (Statement s = c.createStatement()) {
                s.execute("SET tcp_keepalives_idle = 10");
                s.execute("SET tcp_keepalives_interval = 5");
                s.execute("SET tcp_keepalives_count = 3");
                s.execute("SET statement_timeout = 0");
                if (c.getMetaData().getDatabaseMajorVersion() >= 14) {
                    try {
                        s.execute("SET client_connection_check_interval = '5s'");
                    } catch (SQLException e) {
                        // Su alcuni sistemi del server non è disponibile: restano i keepalive.
                        if (!c.getAutoCommit()) {
                            c.rollback();
                        }
                    }
                }
            }
        }
        String pid = one(target, "SELECT pg_backend_pid()");
        String session = one(control, "SELECT pldbg_create_listener()");
        Session out = new Session(control, Integer.parseInt(session));
        // Il punto di ingresso vale solo per la nostra connessione bersaglio: gli altri utenti non si fermano.
        try (PreparedStatement ps = control.prepareStatement(
                "SELECT pldbg_set_global_breakpoint(?, ?::oid, -1, ?)")) {
            ps.setInt(1, out.session);
            ps.setString(2, routineId);
            ps.setInt(3, Integer.parseInt(pid));
            ps.execute();
        }
        return out;
    }

    private static final class Session implements DebugSession {
        private final Connection control;
        private final int session;
        private volatile Statement running;

        Session(Connection control, int session) {
            this.control = control;
            this.session = session;
        }

        private interface Row<T> {
            T read(ResultSet rs) throws SQLException;
        }

        private <T> List<T> query(String sql, Row<T> row, Object... args) throws SQLException {
            try (PreparedStatement ps = control.prepareStatement(sql)) {
                ps.setInt(1, session);
                for (int i = 0; i < args.length; i++) {
                    ps.setObject(i + 2, args[i]);
                }
                running = ps;
                try (ResultSet rs = ps.executeQuery()) {
                    List<T> out = new ArrayList<>();
                    while (rs.next()) {
                        out.add(row.read(rs));
                    }
                    return out;
                } finally {
                    running = null;
                }
            }
        }

        @Override
        public void awaitEntry() throws SQLException {
            query("SELECT pldbg_wait_for_target(?)", rs -> 0);
            query("SELECT * FROM pldbg_wait_for_breakpoint(?)", rs -> 0);
        }

        @Override
        public void setBreakpoint(Breakpoint b) throws SQLException {
            query("SELECT pldbg_set_breakpoint(?, ?::oid, ?)", rs -> 0, b.routineId(), b.line());
        }

        @Override
        public void removeBreakpoint(Breakpoint b) throws SQLException {
            query("SELECT pldbg_drop_breakpoint(?, ?::oid, ?)", rs -> 0, b.routineId(), b.line());
        }

        @Override
        public void resume(Step step) throws SQLException {
            String function = switch (step) {
                case INTO -> "pldbg_step_into";
                case OVER -> "pldbg_step_over";
                case CONTINUE -> "pldbg_continue";
            };
            query("SELECT * FROM " + function + "(?)", rs -> 0);
        }

        @Override
        public List<Frame> stack() throws SQLException {
            return query("SELECT level, func::text, targetname, linenumber FROM pldbg_get_stack(?) ORDER BY level",
                    rs -> new Frame(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getInt(4)));
        }

        @Override
        public List<Variable> variables(int level) throws SQLException {
            query("SELECT * FROM pldbg_select_frame(?, ?)", rs -> 0, level);
            return query("SELECT name, format_type(dtype, NULL), value, varclass = 'A' FROM pldbg_get_variables(?)",
                    rs -> new Variable(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)));
        }

        @Override
        public String source(String routineId) throws SQLException {
            try (PreparedStatement ps = control.prepareStatement("SELECT prosrc FROM pg_proc WHERE oid = ?::oid")) {
                ps.setString(1, routineId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : "";
                }
            }
        }

        @Override
        public void cancel() {
            Statement s = running;
            if (s != null) {
                try {
                    s.cancel();
                } catch (SQLException e) {
                    // La connessione è già persa: la chiude chi chiama.
                }
            }
        }

        @Override
        public void abort() throws SQLException {
            query("SELECT pldbg_abort_target(?)", rs -> 0);
        }
    }
}
