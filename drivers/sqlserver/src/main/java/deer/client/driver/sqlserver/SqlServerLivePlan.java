package deer.client.driver.sqlserver;

import deer.client.db.LivePlanSource;
import java.io.IOException;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Il piano dal vivo di SQL Server: la forma dal piano in corso
 * ({@code sys.dm_exec_query_statistics_xml}), i conteggi da
 * {@code sys.dm_exec_query_profiles}.
 */
final class SqlServerLivePlan implements LivePlanSource {
    private static final int TIMEOUT_SECONDS = 10;

    private static final String PROFILES = "SELECT node_id, MAX(physical_operator_name) AS op, "
            + "SUM(row_count) AS done_rows, MAX(estimate_row_count) AS estimate, MAX(elapsed_time_ms) AS ms, "
            + "MAX(CASE WHEN open_time > 0 THEN 1 ELSE 0 END) AS opened, "
            + "MIN(CASE WHEN close_time > 0 THEN 1 ELSE 0 END) AS closed "
            + "FROM sys.dm_exec_query_profiles WHERE session_id = ? GROUP BY node_id ORDER BY node_id";

    private static final String PLAN = "SELECT CAST(query_plan AS nvarchar(max)) "
            + "FROM sys.dm_exec_query_statistics_xml(?)";

    /** Un'operazione del piano XML. */
    record Shape(int id, int parent, String operation, double estimate) {}

    private record Count(String operation, long rows, double estimate, long millis, State state) {}

    @Override
    public String sessionIdSql() {
        return "SELECT @@SPID";
    }

    @Override
    public String permission() {
        return "VIEW SERVER STATE (VIEW SERVER PERFORMANCE STATE)";
    }

    @Override
    public boolean denied(SQLException error) {
        int code = error.getErrorCode();
        return code == 297 || code == 300 || code == 371;
    }

    @Override
    public List<Step> read(Connection connection, String sessionId) throws SQLException {
        int session = Integer.parseInt(sessionId.strip());
        Map<Integer, Count> counts = new java.util.LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(PROFILES)) {
            ps.setQueryTimeout(TIMEOUT_SECONDS);
            ps.setInt(1, session);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    State state = rs.getInt("closed") == 1 && rs.getInt("opened") == 1 ? State.DONE
                            : rs.getInt("opened") == 1 ? State.RUNNING : State.PENDING;
                    counts.put(rs.getInt("node_id"), new Count(rs.getString("op"), rs.getLong("done_rows"),
                            rs.getDouble("estimate"), rs.getLong("ms"), state));
                }
            }
        }
        if (counts.isEmpty()) {
            return List.of();
        }
        List<Shape> shapes = List.of();
        try (PreparedStatement ps = connection.prepareStatement(PLAN)) {
            ps.setQueryTimeout(TIMEOUT_SECONDS);
            ps.setInt(1, session);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    shapes = shapes(rs.getString(1));
                }
            }
        }
        List<Step> out = new ArrayList<>();
        if (shapes.isEmpty()) {
            // Senza la forma restano le operazioni misurate, una accanto all'altra.
            counts.forEach((id, c) -> out.add(new Step(id, -1, c.operation(), c.estimate(), c.rows(), c.millis(),
                    c.state())));
            return out;
        }
        for (Shape s : shapes) {
            Count c = counts.get(s.id());
            out.add(c == null
                    ? new Step(s.id(), s.parent(), s.operation(), s.estimate(), 0, 0, State.UNMEASURED)
                    : new Step(s.id(), s.parent(), s.operation(), s.estimate(), c.rows(), c.millis(), c.state()));
        }
        return out;
    }

    /** Le operazioni {@code RelOp} del piano XML, ogni padre prima dei figli. */
    static List<Shape> shapes(String xml) throws SQLException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            Element root = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)))
                    .getDocumentElement();
            List<Shape> out = new ArrayList<>();
            walk(root, -1, out, new HashMap<>());
            return out;
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }

    private static void walk(Element element, int parent, List<Shape> out, Map<Integer, Boolean> seen) {
        int here = parent;
        if ("RelOp".equals(element.getLocalName())) {
            int id = Integer.parseInt(element.getAttribute("NodeId"));
            // In un lotto gli identificatori ripartono: si tiene la prima istruzione.
            if (seen.putIfAbsent(id, true) != null) {
                return;
            }
            String operation = element.getAttribute("PhysicalOp");
            Element object = object(element);
            if (object != null) {
                operation += " " + object.getAttribute("Table")
                        + (object.getAttribute("Index").isEmpty() ? "" : "." + object.getAttribute("Index"));
            }
            String estimate = element.getAttribute("EstimateRows");
            out.add(new Shape(id, parent, operation, estimate.isEmpty() ? -1 : Double.parseDouble(estimate)));
            here = id;
        }
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                walk(child, here, out, seen);
            }
        }
    }

    /** L'oggetto letto da questa operazione, non da una sua figlia. */
    private static Element object(Element element) {
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child && !"RelOp".equals(child.getLocalName())) {
                if ("Object".equals(child.getLocalName())) {
                    return child;
                }
                Element found = object(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
