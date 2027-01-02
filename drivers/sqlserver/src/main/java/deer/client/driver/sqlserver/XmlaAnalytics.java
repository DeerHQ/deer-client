package deer.client.driver.sqlserver;

import deer.client.db.analytics.AnalyticsServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/** XMLA su HTTPS con autenticazione di base (ADR 0045). La password resta solo in memoria. */
final class XmlaAnalytics implements AnalyticsServer {
    private static final String XMLA = "urn:schemas-microsoft-com:xml-analysis";
    private static final Pattern ESCAPE = Pattern.compile("_x([0-9A-Fa-f]{4})_");

    @Override
    public Session open(URI url, String user, char[] password) throws IOException {
        if (!"https".equalsIgnoreCase(url.getScheme())) {
            throw new IOException("HTTPS");
        }
        String authorization = user.isEmpty() ? null : "Basic " + Base64.getEncoder()
                .encodeToString((user + ":" + new String(password)).getBytes(StandardCharsets.UTF_8));
        XmlaSession session = new XmlaSession(url, authorization);
        session.begin();
        return session;
    }

    private static final class XmlaSession implements Session {
        private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        private final URI url;
        private final String authorization;
        private volatile String id;

        XmlaSession(URI url, String authorization) {
            this.url = url;
            this.authorization = authorization;
        }

        void begin() throws IOException {
            Element response = send("<BeginSession xmlns=\"" + XMLA + "\" mustUnderstand=\"1\"/>",
                    execution("<Statement/>", ""));
            NodeList session = response.getElementsByTagNameNS("*", "Session");
            if (session.getLength() > 0) {
                id = ((Element) session.item(0)).getAttribute("SessionId");
            }
        }

        private String header() {
            return id == null ? "" : "<Session xmlns=\"" + XMLA + "\" SessionId=\"" + escape(id) + "\"/>";
        }

        @Override
        public Table discover(String requestType, String catalog) throws IOException {
            String restriction = catalog.isEmpty() ? "" : "<Catalog>" + escape(catalog) + "</Catalog>";
            return table(send(header(), "<Discover xmlns=\"" + XMLA + "\"><RequestType>" + escape(requestType)
                    + "</RequestType><Restrictions/><Properties><PropertyList>" + restriction
                    + "<Format>Tabular</Format></PropertyList></Properties></Discover>"));
        }

        @Override
        public Table execute(String catalog, String statement) throws IOException {
            return table(send(header(), execution("<Statement>" + escape(statement) + "</Statement>", catalog)));
        }

        private static String execution(String command, String catalog) {
            return "<Execute xmlns=\"" + XMLA + "\"><Command>" + command + "</Command><Properties><PropertyList>"
                    + (catalog.isEmpty() ? "" : "<Catalog>" + escape(catalog) + "</Catalog>")
                    + "<Format>Tabular</Format></PropertyList></Properties></Execute>";
        }

        @Override
        public void cancel() throws IOException {
            send(header(), execution("<Cancel xmlns=\"http://schemas.microsoft.com/analysisservices/2003/engine\"/>",
                    ""));
        }

        private Element send(String header, String body) throws IOException {
            String envelope = "<Envelope xmlns=\"http://schemas.xmlsoap.org/soap/envelope/\"><Header>" + header
                    + "</Header><Body>" + body + "</Body></Envelope>";
            HttpRequest.Builder request = HttpRequest.newBuilder(url).header("Content-Type", "text/xml; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(envelope, StandardCharsets.UTF_8));
            if (authorization != null) {
                request.header("Authorization", authorization);
            }
            try {
                HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                // Un errore SOAP arriva anche con stato 500: il messaggio utile è nel corpo.
                if (response.statusCode() != 200 && response.statusCode() != 500) {
                    throw new IOException("HTTP " + response.statusCode());
                }
                return parse(response.body());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override
        public void close() {
            if (id != null) {
                try {
                    send("<EndSession xmlns=\"" + XMLA + "\" SessionId=\"" + escape(id) + "\"/>",
                            execution("<Statement/>", ""));
                } catch (IOException e) {
                    // Il server chiude da sé le sessioni rimaste ferme.
                }
            }
            client.shutdownNow();
        }
    }

    static Element parse(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml)).getDocumentElement();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** Il rowset in tabella: le colonne nell'ordine dello schema; un errore del server diventa eccezione. */
    static Table table(Element root) throws IOException {
        NodeList faults = root.getElementsByTagName("faultstring");
        if (faults.getLength() > 0) {
            throw new IOException(faults.item(0).getTextContent());
        }
        NodeList errors = root.getElementsByTagNameNS("*", "Error");
        if (errors.getLength() > 0) {
            throw new IOException(((Element) errors.item(0)).getAttribute("Description"));
        }
        Map<String, String> columns = new LinkedHashMap<>();
        Map<String, String> types = new LinkedHashMap<>();
        NodeList elements = root.getElementsByTagNameNS("http://www.w3.org/2001/XMLSchema", "element");
        for (int i = 0; i < elements.getLength(); i++) {
            Element e = (Element) elements.item(i);
            String field = e.getAttributeNS("urn:schemas-microsoft-com:xml-sql", "field");
            if (!field.isEmpty()) {
                columns.put(e.getAttribute("name"), field);
                types.put(e.getAttribute("name"), e.getAttribute("type"));
            }
        }
        List<List<String>> rows = new ArrayList<>();
        NodeList found = root.getElementsByTagNameNS("urn:schemas-microsoft-com:xml-analysis:rowset", "row");
        for (int i = 0; i < found.getLength(); i++) {
            Element row = (Element) found.item(i);
            Map<String, String> values = new LinkedHashMap<>();
            for (var child = row.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child instanceof Element cell) {
                    values.put(cell.getLocalName(), cell.getTextContent());
                    columns.putIfAbsent(cell.getLocalName(), decode(cell.getLocalName()));
                }
            }
            rows.add(new ArrayList<>(columns.keySet().stream().map(values::get).toList()));
        }
        rows.forEach(r -> {
            while (r.size() < columns.size()) {
                r.add(null);
            }
        });
        return new Table(List.copyOf(columns.values()), rows,
                columns.keySet().stream().map(k -> types.getOrDefault(k, "")).toList());
    }

    static String decode(String name) {
        Matcher m = ESCAPE.matcher(name);
        return m.replaceAll(r -> Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(r.group(1), 16))));
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
