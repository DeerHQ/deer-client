package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.events.Capture;
import deer.client.db.events.CapturedEvent;
import deer.client.db.events.EventSessions;
import deer.client.db.events.Limits;
import deer.client.db.events.SessionInfo;
import deer.client.db.events.SessionSpec;
import deer.client.db.events.TargetSpec;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * Gli Extended Events. Il driver JDBC non offre un flusso di eventi: i dati si
 * rileggono a intervalli dalla memoria o dal file della sessione.
 */
final class SqlServerEventSessions implements EventSessions {
    private static final Set<String> SYSTEM = Set.of("system_health", "alwayson_health", "telemetry_xevents",
            "hkenginexesession", "sp_server_diagnostics session");
    private static final List<String> ACTIONS = List.of("sqlserver.session_id", "sqlserver.database_name",
            "sqlserver.client_app_name", "sqlserver.client_hostname", "sqlserver.username", "sqlserver.sql_text");
    private static final Set<String> HEAVY = Set.of("query_post_execution_showplan", "query_pre_execution_showplan",
            "query_post_compilation_showplan", "query_post_execution_plan_profile", "lock_acquired", "lock_released",
            "wait_info", "wait_completed", "sql_statement_starting", "sp_statement_starting", "sp_statement_completed");

    private final SqlServerPlugin plugin;

    /** Vero su Azure SQL Database: le sessioni stanno nel database, non nel server. */
    private final boolean database;

    SqlServerEventSessions(SqlServerPlugin plugin) {
        this(plugin, false);
    }

    private SqlServerEventSessions(SqlServerPlugin plugin, boolean database) {
        this.plugin = plugin;
        this.database = database;
    }

    @Override
    public EventSessions forServer(Connection connection) throws SQLException {
        try (var st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT CAST(SERVERPROPERTY('EngineEdition') AS int)")) {
            rs.next();
            return new SqlServerEventSessions(plugin, rs.getInt(1) == 5);
        }
    }

    /** I nomi delle viste di catalogo e di stato hanno due forme parallele. */
    private String catalog(String suffix) {
        return (database ? "sys.database_event_session" : "sys.server_event_session") + suffix;
    }

    private String running(String suffix) {
        return (database ? "sys.dm_xe_database_session" : "sys.dm_xe_session") + suffix;
    }

    private String scope() {
        return database ? " ON DATABASE" : " ON SERVER";
    }

    private String q(String name) {
        return plugin.quoteIdentifier(name);
    }

    private static String unicode(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    @Override
    public Optional<Explanation> problem(Connection connection) throws SQLException {
        String sql = "SELECT CAST(SERVERPROPERTY('EngineEdition') AS int), "
                + "HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW SERVER STATE'), "
                + "HAS_PERMS_BY_NAME(NULL, NULL, 'ALTER ANY EVENT SESSION')";
        if (database) {
            sql = "SELECT 0, HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'VIEW DATABASE STATE'), "
                    + "HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'ALTER ANY DATABASE EVENT SESSION')";
        }
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(2) == 1 && rs.getInt(3) == 1 ? Optional.empty()
                    : Optional.of(SqlServerText.EVENTS_PERMISSION.text());
        }
    }

    @Override
    public List<SessionInfo> sessions(Connection connection) throws SQLException {
        String sql = "SELECT s.name, CASE WHEN r.name IS NULL THEN 0 ELSE 1 END FROM " + catalog("s")
                + " s LEFT JOIN " + running("s") + " r ON r.name = s.name ORDER BY s.name";
        List<SessionInfo> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(new SessionInfo(rs.getString(1), rs.getInt(2) == 1, system(rs.getString(1))));
            }
        }
        return out;
    }

    static boolean system(String name) {
        return SYSTEM.contains(name.toLowerCase(java.util.Locale.ROOT));
    }

    @Override
    public List<String> availableEvents(Connection connection) throws SQLException {
        return objects(connection, "event");
    }

    @Override
    public List<String> availableActions(Connection connection) throws SQLException {
        return objects(connection, "action");
    }

    private static List<String> objects(Connection connection, String type) throws SQLException {
        String sql = "SELECT p.name + '.' + o.name FROM sys.dm_xe_objects o "
                + "JOIN sys.dm_xe_packages p ON p.guid = o.package_guid WHERE o.object_type = ? "
                + "AND (o.capabilities IS NULL OR o.capabilities & 1 = 0) "
                + "AND (p.capabilities IS NULL OR p.capabilities & 1 = 0) ORDER BY 1";
        List<String> out = new ArrayList<>();
        try (PreparedStatement st = connection.prepareStatement(sql)) {
            st.setString(1, type);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    @Override
    public SessionSpec definition(Connection connection, String name) throws SQLException {
        Map<String, String> options = new LinkedHashMap<>();
        int id;
        try (PreparedStatement st = connection.prepareStatement("SELECT event_session_id, max_memory, "
                + "event_retention_mode_desc, max_dispatch_latency, max_event_size, memory_partition_mode_desc, "
                + "track_causality, startup_state FROM " + catalog("s") + " WHERE name = ?")) {
            st.setString(1, name);
            try (ResultSet rs = st.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException(name);
                }
                id = rs.getInt(1);
                options.put("MAX_MEMORY", rs.getLong(2) + " KB");
                options.put("EVENT_RETENTION_MODE", rs.getString(3));
                long latency = rs.getLong(4);
                options.put("MAX_DISPATCH_LATENCY", latency <= 0 ? "INFINITE" : latency / 1000 + " SECONDS");
                options.put("MAX_EVENT_SIZE", rs.getLong(5) + " KB");
                options.put("MEMORY_PARTITION_MODE", rs.getString(6));
                options.put("TRACK_CAUSALITY", rs.getBoolean(7) ? "ON" : "OFF");
                options.put("STARTUP_STATE", rs.getBoolean(8) ? "ON" : "OFF");
            }
        }
        Map<Integer, Map<String, String>> fields = new LinkedHashMap<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT object_id, name, value FROM " + catalog("_fields") + " WHERE event_session_id = " + id)) {
            while (rs.next()) {
                Object value = rs.getObject(3);
                if (value != null) {
                    fields.computeIfAbsent(rs.getInt(1), k -> new LinkedHashMap<>())
                            .put(rs.getString(2), literal(value));
                }
            }
        }
        Map<Integer, List<String>> actions = new LinkedHashMap<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT event_id, package, name FROM " + catalog("_actions") + " WHERE event_session_id = " + id)) {
            while (rs.next()) {
                actions.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>())
                        .add(rs.getString(2) + "." + rs.getString(3));
            }
        }
        List<SessionSpec.Event> events = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT event_id, package, name, predicate FROM " + catalog("_events")
                        + " WHERE event_session_id = " + id + " ORDER BY event_id")) {
            while (rs.next()) {
                events.add(new SessionSpec.Event(rs.getString(2) + "." + rs.getString(3),
                        actions.getOrDefault(rs.getInt(1), List.of()),
                        fields.getOrDefault(rs.getInt(1), Map.of()), rs.getString(4)));
            }
        }
        List<TargetSpec> targets = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT target_id, package, name FROM " + catalog("_targets") + " WHERE event_session_id = " + id
                        + " ORDER BY target_id")) {
            while (rs.next()) {
                targets.add(new TargetSpec(rs.getString(2) + "." + rs.getString(3),
                        fields.getOrDefault(rs.getInt(1), Map.of())));
            }
        }
        return new SessionSpec(name, events, targets, options);
    }

    private static String literal(Object value) {
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
        }
        return value instanceof Number ? value.toString() : unicode(value.toString());
    }

    @Override
    public SessionSpec template(Template template, String name, int sessionId, long minMillis, Limits limits) {
        String slow = predicate("", Long.toString(minMillis), "", "");
        String one = "[sqlserver].[session_id]=(" + sessionId + ")";
        List<SessionSpec.Event> events = switch (template) {
            case SLOW_QUERIES -> List.of(event("sqlserver.sql_batch_completed", slow),
                    event("sqlserver.rpc_completed", slow));
            case ERRORS -> List.of(event("sqlserver.error_reported", "[severity]>=(11)"));
            // blocked_process_report arriva solo se il server ha una «blocked process threshold».
            case BLOCKING -> List.of(event("sqlserver.blocked_process_report", ""),
                    event(database ? "sqlserver.database_xml_deadlock_report" : "sqlserver.xml_deadlock_report", ""),
                    event("sqlserver.lock_timeout_greater_than_zero", ""));
            case ONE_SESSION -> List.of(event("sqlserver.sql_batch_completed", one),
                    event("sqlserver.rpc_completed", one), event("sqlserver.error_reported", one));
        };
        Map<String, String> options = new LinkedHashMap<>();
        options.put("MAX_MEMORY", limits.megabytes() * 1024 + " KB");
        options.put("EVENT_RETENTION_MODE", "ALLOW_SINGLE_EVENT_LOSS");
        options.put("MAX_DISPATCH_LATENCY", "1 SECONDS");
        options.put("STARTUP_STATE", "OFF");
        return new SessionSpec(name, events, List.of(target(false, name, limits)), options);
    }

    private static SessionSpec.Event event(String name, String predicate) {
        return new SessionSpec.Event(name, ACTIONS, Map.of(), predicate);
    }

    @Override
    public TargetSpec target(boolean file, String sessionName, Limits limits) {
        Map<String, String> params = new LinkedHashMap<>();
        if (file) {
            params.put("filename", unicode(sessionName + ".xel"));
            params.put("max_file_size", Integer.toString(limits.megabytes()));
            params.put("max_rollover_files", Integer.toString(limits.files()));
            return new TargetSpec("package0.event_file", params);
        }
        params.put("max_events_limit", Integer.toString(limits.events()));
        params.put("max_memory", Integer.toString(limits.megabytes() * 1024));
        return new TargetSpec("package0.ring_buffer", params);
    }

    @Override
    public String predicate(String sessionId, String minMillis, String database, String other) {
        List<String> parts = new ArrayList<>();
        if (!sessionId.isBlank()) {
            parts.add("[sqlserver].[session_id]=(" + Integer.parseInt(sessionId.strip()) + ")");
        }
        if (!minMillis.isBlank()) {
            parts.add("[duration]>=(" + Math.multiplyExact(Long.parseLong(minMillis.strip()), 1000) + ")");
        }
        if (!database.isBlank()) {
            parts.add("[sqlserver].[database_name]=" + unicode(database.strip()));
        }
        if (!other.isBlank()) {
            parts.add(parts.isEmpty() ? other.strip() : "(" + other.strip() + ")");
        }
        return String.join(" AND ", parts);
    }

    @Override
    public String createSql(SessionSpec spec) {
        if (spec.events().isEmpty()) {
            throw new IllegalArgumentException("events");
        }
        List<String> clauses = new ArrayList<>();
        for (SessionSpec.Event e : spec.events()) {
            List<String> inside = new ArrayList<>();
            if (!e.settings().isEmpty()) {
                inside.add("SET " + pairs(e.settings()));
            }
            if (!e.actions().isEmpty()) {
                inside.add("ACTION(" + String.join(", ", e.actions()) + ")");
            }
            if (!e.predicate().isEmpty()) {
                inside.add("WHERE " + e.predicate());
            }
            clauses.add("ADD EVENT " + e.name()
                    + (inside.isEmpty() ? "" : "(" + String.join("\n    ", inside) + ")"));
        }
        List<String> targets = new ArrayList<>();
        for (TargetSpec t : spec.targets()) {
            targets.add("ADD TARGET " + t.name() + (t.params().isEmpty() ? "" : "(SET " + pairs(t.params()) + ")"));
        }
        List<String> options = new ArrayList<>();
        spec.options().forEach((k, v) -> options.add(k + " = " + v));
        return "CREATE EVENT SESSION " + q(spec.name()) + scope() + "\n" + String.join(",\n", clauses)
                // la grammatica vuole la virgola fra eventi e fra destinazioni, non fra i due gruppi
                + (targets.isEmpty() ? "" : "\n" + String.join(",\n", targets))
                + (options.isEmpty() ? "" : "\nWITH (" + String.join(", ", options) + ")") + ";";
    }

    private static String pairs(Map<String, String> values) {
        List<String> out = new ArrayList<>();
        values.forEach((k, v) -> out.add(k + "=(" + v + ")"));
        return String.join(", ", out);
    }

    @Override
    public String startSql(String name) {
        return "ALTER EVENT SESSION " + q(name) + scope() + " STATE = START;";
    }

    @Override
    public String stopSql(String name) {
        return "ALTER EVENT SESSION " + q(name) + scope() + " STATE = STOP;";
    }

    @Override
    public String dropSql(String name) {
        if (system(name)) {
            throw new IllegalArgumentException(name);
        }
        return "DROP EVENT SESSION " + q(name) + scope() + ";";
    }

    @Override
    public boolean heavy(String event) {
        return HEAVY.contains(event.substring(event.indexOf('.') + 1));
    }

    @Override
    public Capture read(Connection connection, String name, int max) throws SQLException {
        String ring = null;
        String file = null;
        long dropped = 0;
        try (PreparedStatement st = connection.prepareStatement("SELECT t.target_name, "
                + "CAST(t.target_data AS nvarchar(max)), s.dropped_event_count + s.dropped_buffer_count "
                + "FROM " + running("s") + " s JOIN " + running("_targets")
                + " t ON t.event_session_address = s.address "
                + "WHERE s.name = ?")) {
            st.setString(1, name);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    if ("ring_buffer".equals(rs.getString(1))) {
                        ring = rs.getString(2);
                    } else if ("event_file".equals(rs.getString(1))) {
                        file = rs.getString(2);
                    }
                    dropped = rs.getLong(3);
                }
            }
        }
        if (ring != null) {
            return ring(ring, dropped, max);
        }
        String path = file != null ? pattern(file) : configuredFile(connection, name);
        if (path == null) {
            return Capture.EMPTY;
        }
        Capture read = readFile(connection, path, max);
        return new Capture(read.events(), read.processed(), dropped, read.truncated());
    }

    /** Il nome del file configurato, per una sessione ferma: tutti i suoi file di rotazione. */
    private String configuredFile(Connection connection, String name) throws SQLException {
        for (TargetSpec t : definition(connection, name).targets()) {
            String filename = t.params().get("filename");
            if (filename != null && filename.startsWith("N'")) {
                return filename.substring(2, filename.length() - 1).replace("''", "'")
                        .replaceFirst("(?i)\\.xel$", "*.xel");
            }
        }
        return null;
    }

    static String pattern(String targetData) throws SQLException {
        Element root = parse(targetData);
        var files = root.getElementsByTagName("File");
        if (files.getLength() == 0) {
            return null;
        }
        return ((Element) files.item(0)).getAttribute("name").replaceFirst("(_\\d+)+\\.xel$", "*.xel");
    }

    @Override
    public Capture readFile(Connection connection, String path, int max) throws SQLException {
        List<CapturedEvent> events = new ArrayList<>();
        long total = 0;
        // Il conteggio viene con le righe: si leggono gli ultimi, ma si dice quanti sono.
        try (PreparedStatement st = connection.prepareStatement("SELECT TOP (?) CAST(event_data AS nvarchar(max)), "
                + "COUNT_BIG(*) OVER () FROM sys.fn_xe_file_target_read_file(?, NULL, NULL, NULL) "
                + "ORDER BY file_name DESC, file_offset DESC")) {
            st.setInt(1, max);
            st.setString(2, path);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    events.add(event(parse(rs.getString(1))));
                    total = rs.getLong(2);
                }
            }
        }
        Collections.reverse(events);
        events.sort(java.util.Comparator.comparing(CapturedEvent::time));
        return new Capture(events, total, 0, total > events.size());
    }

    static Capture ring(String xml, long dropped, int max) throws SQLException {
        Element root = parse(xml);
        List<CapturedEvent> events = new ArrayList<>();
        for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getTagName().equals("event")) {
                events.add(event(e));
            }
        }
        long processed = Math.max(number(root, "totalEventsProcessed"), events.size());
        boolean truncated = number(root, "truncated") > 0 || events.size() > max;
        if (events.size() > max) {
            events = events.subList(events.size() - max, events.size());
        }
        return new Capture(events, processed, dropped + number(root, "droppedCount"), truncated);
    }

    private static long number(Element e, String attribute) {
        String v = e.getAttribute(attribute);
        return v.isEmpty() ? 0 : Long.parseLong(v);
    }

    private static CapturedEvent event(Element e) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element field) {
                // Le enumerazioni hanno il numero in value e il nome in text.
                var text = field.getElementsByTagName("text");
                var value = field.getElementsByTagName("value");
                Node chosen = text.getLength() > 0 ? text.item(0) : value.item(0);
                String content = chosen == null ? "" : chosen.getTextContent();
                if (chosen instanceof Element v && v.getFirstChild() instanceof Element) {
                    content = xml((Element) v.getFirstChild());
                }
                fields.put(field.getAttribute("name"), content);
            }
        }
        return new CapturedEvent(e.getAttribute("name"), e.getAttribute("timestamp"), fields);
    }

    private static String xml(Element element) {
        try {
            var out = new java.io.StringWriter();
            var transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
            transformer.transform(new javax.xml.transform.dom.DOMSource(element),
                    new javax.xml.transform.stream.StreamResult(out));
            return out.toString();
        } catch (javax.xml.transform.TransformerException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Element parse(String xml) throws SQLException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException
                | java.io.IOException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }
}
