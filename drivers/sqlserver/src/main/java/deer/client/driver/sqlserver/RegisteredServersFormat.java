package deer.client.driver.sqlserver;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/** I file {@code .regsrvr} dei server registrati. Dalla stringa di connessione si prende solo l'utente. */
final class RegisteredServersFormat implements ConnectionFileFormat {
    private static final Pattern USER = Pattern.compile("(?i)(?:^|;)\\s*(?:user id|uid)\\s*=\\s*([^;]*)");

    @Override
    public String id() {
        return "regsrvr";
    }

    @Override
    public String displayName() {
        return "SQL Server (.regsrvr)";
    }

    @Override
    public List<String> filePatterns() {
        return List.of("*.regsrvr");
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        List<ImportedConnection> out = new ArrayList<>();
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            NodeList all = f.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(content.replace("\uFEFF", ""))))
                    .getElementsByTagName("RegisteredServers:RegisteredServer");
            for (int i = 0; i < all.getLength(); i++) {
                Element s = (Element) all.item(i);
                String server = child(s, "ServerName");
                if (server.isEmpty()) {
                    continue;
                }
                Matcher user = USER.matcher(child(s, "ConnectionStringWithEncryptedPassword"));
                String name = child(s, "Name");
                int comma = server.indexOf(',');
                int port = 1433;
                String host = server;
                if (comma > 0 && server.substring(comma + 1).strip().matches("\\d{1,5}")) {
                    port = Integer.parseInt(server.substring(comma + 1).strip());
                    host = server.substring(0, comma);
                }
                out.add(new ImportedConnection(name.isEmpty() ? server : name, "sqlserver", "sqlserver",
                        host.replaceFirst("^tcp:", ""), port, "", user.find() ? user.group(1).strip() : "", "",
                        java.util.Map.of(), folder(child(s, "Parent")), null, List.of(), null));
            }
        } catch (ParserConfigurationException | SAXException e) {
            throw new ExplainedIOException(Explanation.of(SqlServerImportProblem.NOT_REGISTERED_SERVERS));
        }
        if (out.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(SqlServerImportProblem.NOT_REGISTERED_SERVERS));
        }
        return out;
    }

    @Override
    public List<String> unrecognized(String content) {
        List<String> out = new ArrayList<>();
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            NodeList all = f.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(content.replace("\uFEFF", ""))))
                    .getElementsByTagName("RegisteredServers:RegisteredServer");
            for (int i = 0; i < all.getLength(); i++) {
                Element s = (Element) all.item(i);
                if (child(s, "ServerName").isEmpty()) {
                    out.add(child(s, "Name").isEmpty() ? "?" : child(s, "Name"));
                }
            }
        } catch (ParserConfigurationException | SAXException | IOException e) {
            return List.of();
        }
        return out;
    }

    /** I sottogruppi dall'indirizzo del padre: {@code …/DatabaseEngineServerGroup/ServerGroup/A/ServerGroup/B}. */
    static String folder(String parent) {
        int root = parent.indexOf("DatabaseEngineServerGroup");
        if (root < 0) {
            return "";
        }
        List<String> names = new ArrayList<>();
        String[] parts = parent.substring(root).split("/");
        for (int i = 1; i + 1 < parts.length; i += 2) {
            names.add(parts[i + 1].replace("%2f", "/").strip());
        }
        return String.join("/", names);
    }

    private static String child(Element server, String name) {
        NodeList found = server.getElementsByTagName("RegisteredServers:" + name);
        return found.getLength() == 0 ? "" : found.item(0).getTextContent().strip();
    }
}
