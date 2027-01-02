package deer.client.driver.sqlserver;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.deadlock.DeadlockDialect;
import deer.client.db.deadlock.DeadlockReport;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * I deadlock che la sessione di eventi {@code system_health} conserva, e il
 * formato dei file {@code .xdl}.
 */
final class SqlServerDeadlocks implements DeadlockDialect {
    /** Quanti rapporti al massimo si tengono: i più recenti. */
    private static final int LIMIT = 200;

    private static final String FILES = "SELECT event_data FROM sys.fn_xe_file_target_read_file("
            + "N'system_health*.xel', NULL, NULL, NULL) WHERE object_name = N'xml_deadlock_report'";

    /** La memoria in RAM, per dove i file non si leggono. */
    private static final String RING = "SELECT CAST(x.e.query('.') AS nvarchar(max)) FROM (SELECT CAST("
            + "t.target_data AS xml) AS d FROM sys.dm_xe_session_targets t JOIN sys.dm_xe_sessions s "
            + "ON s.address = t.event_session_address WHERE s.name = N'system_health' "
            + "AND t.target_name = N'ring_buffer') AS r CROSS APPLY r.d.nodes("
            + "'RingBufferTarget/event[@name=\"xml_deadlock_report\"]') AS x(e)";

    @Override
    public List<String> read(Connection connection) throws SQLException {
        List<String> events;
        try {
            events = column(connection, FILES);
        } catch (SQLException files) {
            try {
                events = column(connection, RING);
            } catch (SQLException ring) {
                files.addSuppressed(ring);
                throw files;
            }
        }
        // Il server li dà dal più vecchio.
        List<String> newest = new ArrayList<>(events.reversed());
        return newest.size() > LIMIT ? List.copyOf(newest.subList(0, LIMIT)) : newest;
    }

    private static List<String> column(Connection connection, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Override
    public Explanation permissionHelp() {
        return SqlServerText.DEADLOCK_PERMISSION.text();
    }

    @Override
    public List<DeadlockReport> parse(String text) {
        Element root = document(text).getDocumentElement();
        List<Element> found = new ArrayList<>();
        if ("deadlock".equals(root.getTagName())) {
            found.add(root);
        } else {
            var nodes = root.getElementsByTagName("deadlock");
            for (int i = 0; i < nodes.getLength(); i++) {
                found.add((Element) nodes.item(i));
            }
        }
        // L'evento del server porta l'ora fuori dal deadlock: si copia dentro, così resta nel file.
        String eventTime = root.getAttribute("timestamp");
        List<DeadlockReport> out = new ArrayList<>();
        for (Element deadlock : found) {
            if (!deadlock.hasAttribute("timestamp") && !eventTime.isEmpty()) {
                deadlock.setAttribute("timestamp", eventTime);
            }
            DeadlockReport report = report(deadlock);
            if (!report.processes().isEmpty()) {
                out.add(report);
            }
        }
        if (out.isEmpty()) {
            throw notAReport();
        }
        return out;
    }

    private static ExplainedArgumentException notAReport() {
        return new ExplainedArgumentException(SqlServerText.DEADLOCK_NOT_A_REPORT.text());
    }

    /** Senza DOCTYPE: un file non può far leggere altri file né indirizzi. */
    private static Document document(String text) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            // Senza questo l'errore finisce anche su stderr.
            builder.setErrorHandler(new DefaultHandler());
            String clean = text.startsWith("\uFEFF") ? text.substring(1) : text;
            return builder.parse(new InputSource(new StringReader(clean.strip())));
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw notAReport();
        }
    }

    private static DeadlockReport report(Element deadlock) {
        List<String> victims = new ArrayList<>();
        for (Element v : all(deadlock, "victimProcess")) {
            victims.add(v.getAttribute("id"));
        }
        if (deadlock.hasAttribute("victim")) {
            victims.add(deadlock.getAttribute("victim"));
        }
        List<DeadlockReport.Process> processes = new ArrayList<>();
        String latest = "";
        for (Element list : children(deadlock, "process-list")) {
            for (Element p : children(list, "process")) {
                String batch = children(p, "inputbuf").stream().map(e -> e.getTextContent().strip())
                        .findFirst().orElse("");
                String statement = all(p, "frame").stream().map(f -> f.getTextContent().strip())
                        .filter(t -> !t.isEmpty() && !"unknown".equalsIgnoreCase(t)).findFirst().orElse(batch);
                String database = p.getAttribute("currentdbname");
                if (database.isEmpty()) {
                    database = p.getAttribute("currentdb");
                }
                processes.add(new DeadlockReport.Process(p.getAttribute("id"), p.getAttribute("spid"),
                        number(p.getAttribute("ecid")), victims.contains(p.getAttribute("id")), database, statement,
                        batch, p.getAttribute("loginname"), p.getAttribute("hostname"), p.getAttribute("clientapp"),
                        p.getAttribute("isolationlevel")));
                String started = p.getAttribute("lastbatchstarted");
                latest = started.compareTo(latest) > 0 ? started : latest;
            }
        }
        List<DeadlockReport.Resource> resources = new ArrayList<>();
        for (Element list : children(deadlock, "resource-list")) {
            for (Element r : elements(list)) {
                resources.add(resource(r, resources.size()));
            }
        }
        String time = deadlock.getAttribute("timestamp");
        return new DeadlockReport(time.isEmpty() ? latest : time, processes, resources, text(deadlock));
    }

    private static DeadlockReport.Resource resource(Element r, int position) {
        String object = r.getAttribute("objectname");
        Optional<Explanation> unresolved = Optional.empty();
        if (object.isEmpty()) {
            for (String key : List.of("objid", "hobtid", "associatedObjectId")) {
                if (!r.getAttribute(key).isEmpty() && !"0".equals(r.getAttribute(key))) {
                    object = key + " " + r.getAttribute(key);
                    unresolved = Optional.of(SqlServerText.DEADLOCK_OFFLINE.text());
                    break;
                }
            }
        }
        String id = r.getAttribute("id");
        return new DeadlockReport.Resource(id.isEmpty() ? r.getTagName() + position : id, r.getTagName(), object,
                r.getAttribute("indexname"), unresolved, locks(r, "owner-list", "owner"),
                locks(r, "waiter-list", "waiter"));
    }

    private static List<DeadlockReport.Lock> locks(Element resource, String list, String tag) {
        List<DeadlockReport.Lock> out = new ArrayList<>();
        for (Element l : children(resource, list)) {
            for (Element e : children(l, tag)) {
                out.add(new DeadlockReport.Lock(e.getAttribute("id"), e.getAttribute("mode")));
            }
        }
        return out;
    }

    @Override
    public List<DeadlockReport> resolve(Connection connection, List<DeadlockReport> reports) {
        List<DeadlockReport> out = new ArrayList<>();
        for (DeadlockReport report : reports) {
            Element deadlock = document(report.document()).getDocumentElement();
            boolean changed = false;
            List<String> missing = new ArrayList<>();
            for (Element list : children(deadlock, "resource-list")) {
                for (Element r : elements(list)) {
                    if (r.getAttribute("objectname").isEmpty() && named(connection, r)) {
                        changed = true;
                    } else if (r.getAttribute("objectname").isEmpty()) {
                        missing.add(r.getAttribute("id"));
                    }
                }
            }
            DeadlockReport named = changed ? report(deadlock) : report;
            out.add(new DeadlockReport(named.time(), named.processes(), named.resources().stream()
                    .map(r -> r.unresolved().isPresent() && missing.contains(r.id())
                            ? new DeadlockReport.Resource(r.id(), r.type(), r.object(), r.index(),
                                    Optional.of(SqlServerText.DEADLOCK_NOT_FOUND.text()), r.owners(), r.waiters())
                            : r)
                    .toList(), named.document()));
        }
        return out;
    }

    /** Scrive nella risorsa il nome della tabella (e dell'indice); falso se non si può sapere. */
    private static boolean named(Connection connection, Element r) {
        int database = number(r.getAttribute("dbid"));
        if (database == 0) {
            return false;
        }
        try {
            long objid = bigNumber(r.getAttribute("objid"));
            if (objid != 0) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT DB_NAME(?), OBJECT_SCHEMA_NAME(?, ?), OBJECT_NAME(?, ?)")) {
                    ps.setInt(1, database);
                    ps.setLong(2, objid);
                    ps.setInt(3, database);
                    ps.setLong(4, objid);
                    ps.setInt(5, database);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && rs.getString(3) != null) {
                            r.setAttribute("objectname", rs.getString(1) + "." + rs.getString(2) + "." + rs.getString(3));
                            return true;
                        }
                    }
                }
                return false;
            }
            long hobt = bigNumber(r.getAttribute(r.hasAttribute("hobtid") ? "hobtid" : "associatedObjectId"));
            String name = databaseName(connection, database);
            if (hobt == 0 || name == null) {
                return false;
            }
            String db = "[" + name.replace("]", "]]") + "]";
            try (PreparedStatement ps = connection.prepareStatement("SELECT s.name, o.name, i.name FROM " + db
                    + ".sys.partitions p JOIN " + db + ".sys.objects o ON o.object_id = p.object_id JOIN " + db
                    + ".sys.schemas s ON s.schema_id = o.schema_id LEFT JOIN " + db
                    + ".sys.indexes i ON i.object_id = p.object_id AND i.index_id = p.index_id WHERE p.hobt_id = ?")) {
                ps.setLong(1, hobt);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return false;
                    }
                    r.setAttribute("objectname", name + "." + rs.getString(1) + "." + rs.getString(2));
                    if (rs.getString(3) != null && r.getAttribute("indexname").isEmpty()) {
                        r.setAttribute("indexname", rs.getString(3));
                    }
                    return true;
                }
            }
        } catch (SQLException e) {
            // Un database non accessibile: l'identificativo resta, con il motivo.
            return false;
        }
    }

    private static String databaseName(Connection connection, int id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT DB_NAME(?)")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static int number(String text) {
        return (int) bigNumber(text);
    }

    private static long bigNumber(String text) {
        try {
            return Long.parseLong(text.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<Element> elements(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                out.add(e);
            }
        }
        return out;
    }

    private static List<Element> children(Element parent, String tag) {
        return elements(parent).stream().filter(e -> tag.equals(e.getTagName())).toList();
    }

    private static List<Element> all(Element parent, String tag) {
        var nodes = parent.getElementsByTagName(tag);
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add((Element) nodes.item(i));
        }
        return out;
    }

    private static String text(Element element) {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            StringWriter out = new StringWriter();
            transformer.transform(new DOMSource(element), new StreamResult(out));
            return out.toString();
        } catch (TransformerException e) {
            throw new IllegalStateException(e);
        }
    }
}
