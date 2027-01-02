package deer.client.driver.oracle;

import deer.client.core.Explanation;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.debug.DebugSession;
import deer.client.db.debug.RoutineDebugger;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Il debug di PL/SQL con {@code DBMS_DEBUG}: la sessione osservata si dichiara con {@code initialize} e
 * {@code debug_on}, l'altra si aggancia e comanda. L'identificativo di una routine è
 * {@code schema|tipo|nome[|sottoprogramma]}, con tipo P (procedura o funzione), B (corpo di package), G (trigger).
 */
final class OracleDebugger implements RoutineDebugger {
    private static final Pattern UNIT = Pattern.compile("(?i)^\\s*CREATE\\s+(OR\\s+REPLACE\\s+)?"
            + "((NON)?EDITIONABLE\\s+)?(PROCEDURE|FUNCTION|PACKAGE\\s+BODY|TRIGGER)\\b");
    private static final Pattern TRIGGER_BLOCK = Pattern.compile("(?i)^\\s*(DECLARE|BEGIN)\\b");

    /** Quanto la sessione osservata aspetta un comando prima di proseguire da sola. */
    private static final int TARGET_SECONDS = 20;

    private static String[] parts(String id) {
        return id.split("\\|");
    }

    @Override
    public boolean debugsPackages() {
        return true;
    }

    @Override
    public String breakpointId(String targetId) {
        String[] p = parts(targetId);
        return p[0] + "|" + p[1] + "|" + p[2];
    }

    @Override
    public List<Target> targets(Connection control, MetaNode routine) throws SQLException {
        String owner = routine.schema();
        String name = routine.name();
        if (routine.kind() == MetaKind.TRIGGER) {
            return trigger(control, owner, name);
        }
        boolean pack = routine.kind() == MetaKind.PACKAGE;
        String sql = "SELECT " + (pack ? "procedure_name" : "object_name") + ", subprogram_id FROM all_procedures "
                + "WHERE owner = ? AND object_name = ?"
                + (pack ? " AND procedure_name IS NOT NULL" : " AND object_type IN ('PROCEDURE', 'FUNCTION')")
                + " ORDER BY subprogram_id";
        List<Target> out = new ArrayList<>();
        try (PreparedStatement ps = control.prepareStatement(sql)) {
            ps.setString(1, owner);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String sub = rs.getString(1);
                    out.add(target(control, owner, pack ? name : null, sub, rs.getInt(2)));
                }
            }
        }
        return out;
    }

    private Target target(Connection c, String owner, String pack, String name, int subprogram) throws SQLException {
        List<String> names = new ArrayList<>();
        List<String> signature = new ArrayList<>();
        String returns = null;
        try (PreparedStatement ps = c.prepareStatement("SELECT argument_name, position, data_type, type_owner, "
                + "type_name, type_subname FROM all_arguments WHERE owner = ? AND object_name = ? AND "
                + (pack == null ? "package_name IS NULL AND ? IS NULL" : "package_name = ?")
                + " AND subprogram_id = ? AND data_level = 0 AND data_type IS NOT NULL ORDER BY position")) {
            ps.setString(1, owner);
            ps.setString(2, name);
            ps.setString(3, pack);
            ps.setInt(4, subprogram);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString(5) == null ? rs.getString(3)
                            : rs.getString(4) + "." + rs.getString(5)
                                    + (rs.getString(6) == null ? "" : "." + rs.getString(6));
                    if (rs.getInt(2) == 0) {
                        returns = type;
                    } else {
                        names.add(rs.getString(1));
                        signature.add(rs.getString(1) + " " + type);
                    }
                }
            }
        }
        String qualified = quote(owner) + "." + (pack == null ? "" : quote(pack) + ".") + quote(name);
        String id = owner + "|" + (pack == null ? "P|" + name : "B|" + pack + "|" + name);
        String label = (pack == null ? "" : pack + ".") + name + "(" + String.join(", ", signature) + ")";
        return new Target(id, label, call(qualified, names, returns));
    }

    private static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    /** Il blocco che chiama la routine, con un NULL per argomento da sostituire. */
    static String call(String name, List<String> arguments, String returns) {
        List<String> values = arguments.stream().map(a -> quote(a) + " => NULL").toList();
        String invocation = name + (values.isEmpty() ? "" : "(" + String.join(", ", values) + ")");
        if (returns == null) {
            return "BEGIN\n    " + invocation + ";\nEND;";
        }
        String type = switch (returns) {
            case "VARCHAR2", "NVARCHAR2", "CHAR", "NCHAR", "RAW" -> returns + "(4000)";
            case "PL/SQL BOOLEAN" -> "BOOLEAN";
            case "BINARY_INTEGER", "PL/SQL PLS_INTEGER" -> "PLS_INTEGER";
            case "REF CURSOR" -> "SYS_REFCURSOR";
            default -> returns;
        };
        return "DECLARE\n    result " + type + ";\nBEGIN\n    result := " + invocation + ";\nEND;";
    }

    private List<Target> trigger(Connection control, String owner, String name) throws SQLException {
        try (PreparedStatement ps = control.prepareStatement("SELECT table_owner, table_name, triggering_event "
                + "FROM all_triggers WHERE owner = ? AND trigger_name = ?")) {
            ps.setString(1, owner);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return List.of();
                }
                String table = rs.getString(2) == null ? "/* table */" : quote(rs.getString(1)) + "."
                        + quote(rs.getString(2));
                String event = rs.getString(3);
                String sql = event.contains("INSERT") ? "INSERT INTO " + table + " (/* column */) VALUES (NULL)"
                        : event.contains("UPDATE") ? "UPDATE " + table + " SET /* column = column */ WHERE 1 = 0"
                                : "DELETE FROM " + table + " WHERE 1 = 0";
                return List.of(new Target(owner + "|G|" + name, owner + "." + name, sql, true));
            }
        }
    }

    @Override
    public Check check(Connection control, String routineId) throws SQLException {
        String[] p = parts(routineId);
        List<Explanation> missing = new ArrayList<>();
        List<String> commands = new ArrayList<>();
        String user;
        try (Statement s = control.createStatement();
                ResultSet rs = s.executeQuery("SELECT SYS_CONTEXT('USERENV', 'SESSION_USER') FROM dual")) {
            rs.next();
            user = rs.getString(1);
        }
        Set<String> privileges = new java.util.HashSet<>();
        try (Statement s = control.createStatement();
                ResultSet rs = s.executeQuery("SELECT privilege FROM session_privs")) {
            while (rs.next()) {
                privileges.add(rs.getString(1));
            }
        }
        if (!privileges.contains("DEBUG CONNECT SESSION")) {
            missing.add(OracleText.DEBUG_CONNECT.text());
            commands.add("GRANT DEBUG CONNECT SESSION TO " + quote(user) + ";");
        }
        if (!p[0].equals(user) && !privileges.contains("DEBUG ANY PROCEDURE")) {
            try (PreparedStatement ps = control.prepareStatement("SELECT 1 FROM all_tab_privs WHERE privilege = "
                    + "'DEBUG' AND table_schema = ? AND table_name = ?")) {
                ps.setString(1, p[0]);
                ps.setString(2, p[2]);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        missing.add(OracleText.DEBUG_PRIVILEGE.text());
                        commands.add("GRANT DEBUG ON " + quote(p[0]) + "." + quote(p[2]) + " TO " + quote(user) + ";");
                    }
                }
            }
        }
        return new Check(List.copyOf(missing), String.join("\n", commands));
    }

    @Override
    public List<Integer> bodyStarts(String sourceText) {
        List<Integer> out = new ArrayList<>();
        String[] lines = sourceText.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            var unit = UNIT.matcher(lines[i]);
            if (!unit.find()) {
                continue;
            }
            if (!unit.group(4).equalsIgnoreCase("TRIGGER")) {
                out.add(i);
                continue;
            }
            // In un trigger le righe del debugger si contano dal blocco, non dall'intestazione.
            for (int j = i; j < lines.length; j++) {
                if (TRIGGER_BLOCK.matcher(lines[j]).find()) {
                    out.add(j);
                    break;
                }
            }
        }
        return out;
    }

    @Override
    public List<Explanation> notRolledBack() {
        return List.of(OracleText.DEBUG_KEEP_SEQUENCES.text(), OracleText.DEBUG_KEEP_AUTONOMOUS.text(),
                OracleText.DEBUG_KEEP_EXTERNAL.text(), OracleText.DEBUG_KEEP_FILES.text());
    }

    private static String targetSetup(String debugId, String behaviour) {
        return "DECLARE\n    id VARCHAR2(128);\n    t BINARY_INTEGER;\nBEGIN\n"
                + "    id := DBMS_DEBUG.initialize('" + debugId + "');\n"
                + "    t := DBMS_DEBUG.set_timeout(" + TARGET_SECONDS + ");\n"
                + "    DBMS_DEBUG.set_timeout_behaviour(DBMS_DEBUG." + behaviour + ");\n"
                + "    DBMS_DEBUG.debug_on;\nEND;";
    }

    @Override
    public Optional<String> externalCode(String debugId) {
        if (!debugId.matches("\\w{1,100}")) {
            return Optional.empty();
        }
        return Optional.of("ALTER SESSION SET PLSQL_DEBUG = TRUE;\n\n"
                + targetSetup(debugId, "nodebug_on_timeout") + "\n/\n");
    }

    @Override
    public DebugSession open(Connection control, Connection target, String routineId) throws SQLException {
        String id = "DEER_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        try (Statement s = target.createStatement()) {
            s.execute("ALTER SESSION SET PLSQL_DEBUG = TRUE");
            s.execute(targetSetup(id, "abort_on_timeout"));
        }
        return new Session(control, id, routineId, false);
    }

    @Override
    public DebugSession attach(Connection control, String debugId, String routineId) throws SQLException {
        return new Session(control, debugId, routineId, true);
    }

    @Override
    public List<DebugObject> debugObjects(Connection control, String routineId) throws SQLException {
        String[] p = parts(routineId);
        String type = p[1].equals("B") ? "= 'PACKAGE BODY'" : p[1].equals("G") ? "= 'TRIGGER'"
                : "IN ('PROCEDURE', 'FUNCTION')";
        List<DebugObject> out = new ArrayList<>(settings(control,
                "owner = ? AND name = ? AND type " + type, p[0], p[2]));
        out.addAll(settings(control, "(owner, name, type) IN (SELECT referenced_owner, referenced_name, "
                + "DECODE(referenced_type, 'PACKAGE', 'PACKAGE BODY', referenced_type) FROM all_dependencies "
                + "WHERE owner = ? AND name = ? AND referenced_owner NOT IN ('SYS', 'PUBLIC', 'SYSTEM'))",
                p[0], p[2]));
        return out.stream().distinct().toList();
    }

    @Override
    public List<DebugObject> compiledForDebug(Connection control, String routineId) throws SQLException {
        return settings(control, "owner = ? AND plsql_debug = ?", parts(routineId)[0], "TRUE");
    }

    private static List<DebugObject> settings(Connection c, String where, String first, String second)
            throws SQLException {
        List<DebugObject> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT owner, name, type, plsql_debug "
                + "FROM all_plsql_object_settings WHERE " + where + " AND type IN "
                + "('PROCEDURE', 'FUNCTION', 'PACKAGE BODY', 'TRIGGER', 'PACKAGE', 'TYPE BODY') ORDER BY name, type")) {
            ps.setString(1, first);
            ps.setString(2, second);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new DebugObject(rs.getString(1), rs.getString(2), rs.getString(3),
                            "TRUE".equals(rs.getString(4))));
                }
            }
        }
        return out;
    }

    @Override
    public String compileSql(DebugObject o, boolean debug) {
        String what = switch (o.type()) {
            case "PACKAGE BODY" -> "PACKAGE";
            case "TYPE BODY" -> "TYPE";
            default -> o.type();
        };
        String part = o.type().endsWith(" BODY") ? " BODY" : o.type().equals("PACKAGE") ? " SPECIFICATION" : "";
        return "ALTER " + what + " " + quote(o.schema()) + "." + quote(o.name()) + " COMPILE" + part
                + " PLSQL_DEBUG = " + (debug ? "TRUE" : "FALSE") + " REUSE SETTINGS";
    }

    /** Dove il server dice di essere dopo un comando. */
    private record Stop(boolean timeout, boolean exit, String owner, String name) {}

    private static final class Session implements DebugSession {
        private static final String INFO = "DBMS_DEBUG.info_getStackDepth + DBMS_DEBUG.info_getBreakpoint "
                + "+ DBMS_DEBUG.info_getLineinfo";
        private static final int ELEMENTS = 100;

        private final Connection control;
        private final String routine;
        private final boolean external;
        private final ReentrantLock lock = new ReentrantLock();
        private final ScheduledExecutorService pinger = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("debug-ping").factory());
        private final Map<RoutineDebugger.Breakpoint, Integer> breakpoints = new HashMap<>();
        private final Map<String, String> sources = new HashMap<>();
        private volatile boolean cancelled;
        private volatile boolean exited;
        private List<Frame> last = List.of();

        Session(Connection control, String debugId, String routine, boolean external) throws SQLException {
            this.control = control;
            this.routine = routine;
            this.external = external;
            control.setAutoCommit(true);
            try (CallableStatement cs = control.prepareCall("DECLARE t BINARY_INTEGER; BEGIN "
                    + "DBMS_DEBUG.attach_session(?); t := DBMS_DEBUG.set_timeout(2); END;")) {
                cs.setString(1, debugId);
                cs.execute();
            }
            pinger.scheduleWithFixedDelay(this::ping, 5, 5, TimeUnit.SECONDS);
        }

        /** Tiene ferma la sessione osservata: senza ping, dopo il suo tempo massimo prosegue o si annulla. */
        private void ping() {
            if (lock.tryLock()) {
                try (Statement s = control.createStatement()) {
                    s.execute("BEGIN DBMS_DEBUG.ping; END;");
                } catch (SQLException e) {
                    // Connessione chiusa o persa: non c'è più nulla da tenere fermo.
                    pinger.shutdown();
                } finally {
                    lock.unlock();
                }
            }
        }

        private Stop command(String call) throws SQLException {
            lock.lock();
            try (CallableStatement cs = control.prepareCall("DECLARE ri DBMS_DEBUG.runtime_info; st BINARY_INTEGER; "
                    + "BEGIN st := " + call + "; "
                    + "? := CASE st WHEN DBMS_DEBUG.success THEN 0 WHEN DBMS_DEBUG.error_timeout THEN 1 ELSE 2 END; "
                    + "? := CASE WHEN ri.reason = DBMS_DEBUG.reason_knl_exit THEN 1 ELSE 0 END; "
                    + "? := ri.program.owner; ? := ri.program.name; END;")) {
                cs.registerOutParameter(1, Types.INTEGER);
                cs.registerOutParameter(2, Types.INTEGER);
                cs.registerOutParameter(3, Types.VARCHAR);
                cs.registerOutParameter(4, Types.VARCHAR);
                cs.execute();
                if (cs.getInt(1) == 2) {
                    throw new SQLException("DBMS_DEBUG ha rifiutato il comando");
                }
                return new Stop(cs.getInt(1) == 1, cs.getInt(2) == 1, cs.getString(3), cs.getString(4));
            } finally {
                lock.unlock();
            }
        }

        private static String synchronize() {
            return "DBMS_DEBUG.synchronize(ri, " + INFO + ")";
        }

        /** Ripete l'attesa finché il programma si ferma, o finché non la si interrompe. */
        private Stop await(String first) throws SQLException {
            cancelled = false;
            Stop stop = command(first);
            while (stop.timeout()) {
                if (cancelled) {
                    throw new SQLException("Attesa interrotta");
                }
                stop = command(synchronize());
            }
            return stop;
        }

        private static String flags(Step step) {
            return switch (step) {
                case INTO -> "DBMS_DEBUG.break_any_call";
                case OVER -> "DBMS_DEBUG.break_next_line";
                case CONTINUE -> "0";
            };
        }

        private Stop proceed(Step step) throws SQLException {
            return await("DBMS_DEBUG.continue(ri, " + flags(step) + ", " + INFO + ")");
        }

        private boolean inRoutine(Stop stop) {
            String[] p = parts(routine);
            return p[0].equals(stop.owner()) && p[2].equals(stop.name());
        }

        @Override
        public void awaitEntry() throws SQLException {
            Stop stop = await(synchronize());
            // Prima si passa dal blocco che chiama: si entra finché si arriva nella routine.
            for (int i = 0; i < 500 && !inRoutine(stop); i++) {
                stop = stop.exit() ? await(synchronize()) : proceed(Step.INTO);
            }
            if (!inRoutine(stop)) {
                throw new SQLException("La routine non è stata chiamata");
            }
        }

        @Override
        public boolean finished() {
            return exited;
        }

        @Override
        public void resume(Step step) throws SQLException {
            Stop stop = proceed(step);
            // Tornati nel blocco anonimo del chiamante non c'è più nulla da mostrare.
            if (!stop.exit() && stop.name() == null) {
                if (external) {
                    command("DBMS_DEBUG.continue(ri, 0, 0)");
                    exited = true;
                    return;
                }
                stop = proceed(Step.CONTINUE);
            }
            exited = stop.exit();
        }

        @Override
        public void setBreakpoint(RoutineDebugger.Breakpoint b) throws SQLException {
            String[] p = parts(b.routineId());
            String namespace = switch (p[1]) {
                case "B" -> "namespace_pkg_body";
                case "G" -> "namespace_trigger";
                default -> "namespace_pkgspec_or_toplevel";
            };
            lock.lock();
            try (CallableStatement cs = control.prepareCall("DECLARE pi DBMS_DEBUG.program_info; "
                    + "n BINARY_INTEGER; st BINARY_INTEGER; BEGIN pi.namespace := DBMS_DEBUG." + namespace + "; "
                    + "pi.owner := ?; pi.name := ?; pi.dblink := NULL; "
                    + "st := DBMS_DEBUG.set_breakpoint(pi, ?, n); "
                    + "? := CASE WHEN st = DBMS_DEBUG.success THEN n ELSE -1 END; END;")) {
                cs.setString(1, p[0]);
                cs.setString(2, p[2]);
                cs.setInt(3, b.line());
                cs.registerOutParameter(4, Types.INTEGER);
                cs.execute();
                // Una riga senza codice non prende il punto: si prosegue senza.
                if (cs.getInt(4) >= 0) {
                    breakpoints.put(b, cs.getInt(4));
                }
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void removeBreakpoint(RoutineDebugger.Breakpoint b) throws SQLException {
            Integer number = breakpoints.remove(b);
            if (number == null) {
                return;
            }
            lock.lock();
            try (CallableStatement cs = control.prepareCall(
                    "DECLARE st BINARY_INTEGER; BEGIN st := DBMS_DEBUG.delete_breakpoint(?); END;")) {
                cs.setInt(1, number);
                cs.execute();
            } finally {
                lock.unlock();
            }
        }

        private record Line(String owner, String name, String namespace, int line) {}

        @Override
        public List<Frame> stack() throws SQLException {
            List<Line> lines = new ArrayList<>();
            String current;
            lock.lock();
            try (CallableStatement cs = control.prepareCall("DECLARE bt DBMS_DEBUG.backtrace_table; "
                    + "ri DBMS_DEBUG.runtime_info; st BINARY_INTEGER; i BINARY_INTEGER; res VARCHAR2(32767); BEGIN "
                    + "DBMS_DEBUG.print_backtrace(bt); i := bt.FIRST; WHILE i IS NOT NULL LOOP "
                    + "res := res || bt(i).owner || CHR(1) || bt(i).name || CHR(1) || CASE bt(i).namespace "
                    + "WHEN DBMS_DEBUG.namespace_pkg_body THEN 'B' WHEN DBMS_DEBUG.namespace_trigger THEN 'G' "
                    + "ELSE 'P' END || CHR(1) || bt(i).line# || CHR(2); i := bt.NEXT(i); END LOOP; "
                    + "st := DBMS_DEBUG.get_runtime_info(" + INFO + ", ri); "
                    + "? := res; ? := ri.program.name || CHR(1) || ri.line#; END;")) {
                cs.registerOutParameter(1, Types.VARCHAR);
                cs.registerOutParameter(2, Types.VARCHAR);
                cs.execute();
                for (String row : String.valueOf(cs.getString(1)).split("\u0002")) {
                    String[] f = row.split("\u0001", -1);
                    if (f.length == 4) {
                        lines.add(new Line(f[0], f[1], f[2], f[3].isEmpty() ? 0 : Integer.parseInt(f[3])));
                    }
                }
                current = cs.getString(2);
            } finally {
                lock.unlock();
            }
            // L'ordine della tabella non è garantito: il livello 0 è quello della riga corrente.
            if (!lines.isEmpty() && current != null
                    && !current.equals(lines.getFirst().name() + "\u0001" + lines.getFirst().line())) {
                lines = lines.reversed();
            }
            List<Frame> out = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                Line l = lines.get(i);
                if (!l.name().isEmpty()) {
                    out.add(new Frame(i, l.owner() + "|" + l.namespace() + "|" + l.name(), l.name(), l.line()));
                }
            }
            last = out;
            return out;
        }

        @Override
        public String source(String routineId) throws SQLException {
            String cached = sources.get(routineId);
            if (cached != null) {
                return cached;
            }
            String[] p = parts(routineId);
            String sql = p[1].equals("G")
                    ? "SELECT trigger_body FROM all_triggers WHERE owner = ? AND trigger_name = ?"
                    : "SELECT text FROM all_source WHERE owner = ? AND name = ? AND type "
                            + (p[1].equals("B") ? "= 'PACKAGE BODY'" : "IN ('PROCEDURE', 'FUNCTION')")
                            + " ORDER BY line";
            StringBuilder text = new StringBuilder();
            lock.lock();
            try (PreparedStatement ps = control.prepareStatement(sql)) {
                ps.setString(1, p[0]);
                ps.setString(2, p[2]);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        text.append(rs.getString(1));
                    }
                }
            } finally {
                lock.unlock();
            }
            sources.put(routineId, text.toString());
            return text.toString();
        }

        /** Il valore di ogni nome: V valore, N nullo, I collezione; gli altri non sono visibili. */
        private Map<String, String[]> values(int level, List<String> names) throws SQLException {
            Map<String, String[]> out = new LinkedHashMap<>();
            for (int from = 0; from < names.size(); from += 200) {
                lock.lock();
                try (CallableStatement cs = control.prepareCall("DECLARE names VARCHAR2(32767) := ?; "
                        + "frame BINARY_INTEGER := ?; res CLOB; n VARCHAR2(4000); v VARCHAR2(32767); "
                        + "st BINARY_INTEGER; i PLS_INTEGER := 1; BEGIN LOOP "
                        + "n := REGEXP_SUBSTR(names, '[^' || CHR(10) || ']+', 1, i); EXIT WHEN n IS NULL; v := NULL; "
                        + "st := DBMS_DEBUG.get_value(n, frame, v); "
                        + "res := res || n || CHR(1) || CASE st WHEN DBMS_DEBUG.success THEN 'V' "
                        + "WHEN DBMS_DEBUG.error_nullvalue THEN 'N' WHEN DBMS_DEBUG.error_nullcollection THEN 'N' "
                        + "WHEN DBMS_DEBUG.error_indexed_table THEN 'I' ELSE 'X' END || CHR(1) || SUBSTR(v, 1, 1000) "
                        + "|| CHR(2); i := i + 1; END LOOP; ? := res; END;")) {
                    cs.setString(1, String.join("\n", names.subList(from, Math.min(names.size(), from + 200))));
                    cs.setInt(2, level);
                    cs.registerOutParameter(3, Types.CLOB);
                    cs.execute();
                    String text = cs.getString(3);
                    for (String row : text == null ? new String[0] : text.split("\u0002")) {
                        String[] f = row.split("\u0001", -1);
                        if (f.length == 3 && !f[1].equals("X")) {
                            out.put(f[0], new String[] {f[1], f[2]});
                        }
                    }
                } finally {
                    lock.unlock();
                }
            }
            return out;
        }

        private List<Integer> indexes(int level, String name) throws SQLException {
            lock.lock();
            try (CallableStatement cs = control.prepareCall("DECLARE t DBMS_DEBUG.index_table; "
                    + "h DBMS_DEBUG.program_info; st BINARY_INTEGER; k BINARY_INTEGER; c PLS_INTEGER := 0; "
                    + "res VARCHAR2(32767); BEGIN st := DBMS_DEBUG.get_indexes(?, ?, h, t); "
                    + "IF st = DBMS_DEBUG.success THEN k := t.FIRST; WHILE k IS NOT NULL AND c < " + ELEMENTS
                    + " LOOP res := res || t(k) || ','; c := c + 1; k := t.NEXT(k); END LOOP; END IF; ? := res; END;")) {
                cs.setString(1, name);
                cs.setInt(2, level);
                cs.registerOutParameter(3, Types.VARCHAR);
                cs.execute();
                String text = cs.getString(3);
                return text == null ? List.of()
                        : java.util.Arrays.stream(text.split(",")).map(Integer::valueOf).toList();
            } finally {
                lock.unlock();
            }
        }

        /** Le colonne di una tabella %ROWTYPE; vuoto per gli altri tipi. */
        private List<String> columns(String owner, String type) throws SQLException {
            if (!type.endsWith("%rowtype")) {
                return List.of();
            }
            String[] name = type.substring(0, type.length() - "%rowtype".length()).toUpperCase(Locale.ROOT)
                    .split("\\.");
            List<String> out = new ArrayList<>();
            lock.lock();
            try (PreparedStatement ps = control.prepareStatement("SELECT column_name FROM all_tab_columns "
                    + "WHERE owner = ? AND table_name = ? ORDER BY column_id")) {
                ps.setString(1, name.length > 1 ? name[0] : owner);
                ps.setString(2, name[name.length - 1]);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getString(1).toLowerCase(Locale.ROOT));
                    }
                }
            } finally {
                lock.unlock();
            }
            return out;
        }

        @Override
        public List<Variable> variables(int level) throws SQLException {
            Frame frame = last.stream().filter(f -> f.level() == level).findFirst().orElse(null);
            if (frame == null) {
                return List.of();
            }
            Map<String, PlsqlDeclarations.Declared> declared = PlsqlDeclarations.parse(source(frame.routineId()));
            Map<String, List<String>> fields = new HashMap<>();
            List<String> names = new ArrayList<>();
            for (var entry : declared.entrySet()) {
                List<String> own = new ArrayList<>(columns(parts(frame.routineId())[0], entry.getValue().type()));
                entry.getValue().fields().stream().filter(f -> !own.contains(f)).forEach(own::add);
                fields.put(entry.getKey(), own);
                names.add(entry.getKey());
                own.forEach(f -> names.add(entry.getKey() + "." + f));
            }
            Map<String, String[]> values = values(level, names);
            List<Variable> out = new ArrayList<>();
            for (var entry : declared.entrySet()) {
                String name = entry.getKey();
                String type = entry.getValue().type();
                String[] own = values.get(name);
                List<Variable> children = new ArrayList<>();
                for (String field : fields.get(name)) {
                    String[] value = values.get(name + "." + field);
                    if (value != null) {
                        children.add(new Variable(field, "", value[0].equals("N") ? null : value[1], false));
                    }
                }
                if (own != null && own[0].equals("I")) {
                    List<Integer> indexes = indexes(level, name);
                    var elements = values(level, indexes.stream().map(i -> name + "(" + i + ")").toList());
                    for (int i : indexes) {
                        String[] value = elements.get(name + "(" + i + ")");
                        if (value != null) {
                            children.add(new Variable("[" + i + "]", "", value[0].equals("N") ? null : value[1],
                                    false));
                        }
                    }
                    out.add(new Variable(name, type, "(" + children.size() + ")", false, children));
                } else if (!children.isEmpty()) {
                    String summary = children.stream().map(c -> String.valueOf(c.value()))
                            .collect(java.util.stream.Collectors.joining(", ", "(", ")"));
                    out.add(new Variable(name, type, summary, false, children));
                } else if (own != null) {
                    out.add(new Variable(name, type, own[0].equals("N") ? null : own[1], false));
                }
            }
            return out;
        }

        @Override
        public List<Variable> children(Variable variable) {
            return variable.children();
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        /** La propria routine si annulla; la sessione di un altro si lascia andare avanti, senza toccarla. */
        @Override
        public void abort() throws SQLException {
            pinger.shutdown();
            lock.lock();
            try {
                if (!external) {
                    command("DBMS_DEBUG.continue(ri, DBMS_DEBUG.abort_execution, 0)");
                    return;
                }
                for (RoutineDebugger.Breakpoint b : List.copyOf(breakpoints.keySet())) {
                    removeBreakpoint(b);
                }
                command("DBMS_DEBUG.continue(ri, 0, 0)");
                try (Statement s = control.createStatement()) {
                    s.execute("BEGIN DBMS_DEBUG.detach_session; END;");
                }
            } finally {
                lock.unlock();
            }
        }
    }
}
