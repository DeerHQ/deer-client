package deer.client.connections.importers;

import deer.client.core.ClearSecrets;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.SshSettings;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Le sorgenti dati di DataGrip e degli altri IDE JetBrains:
 * {@code .idea/dataSources.xml}, con nome, driver e URL JDBC, e accanto
 * {@code dataSources.local.xml}, con l'utente e il tunnel SSH, che si legge
 * se c'è ({@link #parse(String, String)}). Le password non stanno in questi
 * file (le tiene l'IDE nel portachiavi): ogni connessione lo dice nelle note.
 * Il parser XML rifiuta DOCTYPE ed entità esterne.
 */
public final class DataGripFormat implements ConnectionFileFormat {
    /** Identificatore del formato. */
    public static final String ID = "jetbrains";

    /** Il file con utenti e tunnel, accanto a {@code dataSources.xml}. */
    public static final String LOCAL_FILE = "dataSources.local.xml";

    /** La nota che accompagna ogni connessione importata. */
    public static final Explanation PASSWORD_NOTE = Explanation.of(ImportProblem.JETBRAINS_PASSWORD);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "DataGrip / IntelliJ (dataSources.xml)";
    }

    @Override
    public List<String> filePatterns() {
        return List.of("dataSources.xml", "*.xml");
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        return parse(content, null);
    }

    /**
     * Legge {@code dataSources.xml} e, se c'è, {@code dataSources.local.xml},
     * che aggiunge utente e tunnel SSH alle sorgenti con lo stesso uuid o nome.
     *
     * @param content il testo di {@code dataSources.xml}
     * @param local il testo di {@code dataSources.local.xml}, o {@code null}
     */
    public List<ImportedConnection> parse(String content, String local) throws IOException {
        if (content == null || content.isBlank()) {
            throw new ExplainedIOException(Explanation.of(FileProblem.EMPTY));
        }
        Document doc = SafeXml.parse(content);
        NodeList sources = doc.getElementsByTagName("data-source");
        if (sources.getLength() == 0) {
            throw new ExplainedIOException(Explanation.of(ImportProblem.JETBRAINS_NO_SOURCES));
        }
        boolean anyUrl = false;
        for (int i = 0; i < sources.getLength(); i++) {
            if (!child((Element) sources.item(i), "jdbc-url").isEmpty()) {
                anyUrl = true;
            }
        }
        if (!anyUrl && content.contains("dataSourceStorageLocal")) {
            throw new ExplainedIOException(Explanation.of(ImportProblem.JETBRAINS_LOCAL_FILE, LOCAL_FILE));
        }
        Map<String, Element> locals = new LinkedHashMap<>();
        if (local != null && !local.isBlank()) {
            NodeList l = SafeXml.parse(local).getElementsByTagName("data-source");
            for (int i = 0; i < l.getLength(); i++) {
                Element e = (Element) l.item(i);
                locals.putIfAbsent(key(e), e);
            }
        }
        List<ImportedConnection> out = new ArrayList<>();
        for (int i = 0; i < sources.getLength(); i++) {
            Element e = (Element) sources.item(i);
            out.add(connection(e, locals.get(key(e))));
        }
        return out;
    }

    private static ImportedConnection connection(Element e, Element local) {
        List<Explanation> notes = new ArrayList<>();
        notes.add(PASSWORD_NOTE);
        String name = e.getAttribute("name").strip();
        String url = child(e, "jdbc-url");
        String hint = child(e, "driver-ref");
        String user = child(e, "user-name");
        if (user.isEmpty() && local != null) {
            user = child(local, "user-name");
        }
        Map<String, String> props = new LinkedHashMap<>();
        Element dp = first(e, "driver-properties");
        if (dp != null) {
            NodeList ps = dp.getElementsByTagName("property");
            for (int j = 0; j < ps.getLength(); j++) {
                Element p = (Element) ps.item(j);
                if (!p.getAttribute("name").isBlank()) {
                    props.put(p.getAttribute("name").strip(), p.getAttribute("value"));
                }
            }
        }
        if (!ClearSecrets.secretProperties(props).isEmpty()) {
            notes.add(Explanation.of(ImportProblem.SECRET_PROPERTIES,
                    String.join(", ", ClearSecrets.secretProperties(props))));
        }
        String host = "";
        int port = 0;
        String database = "";
        Optional<UrlParts> parts = UrlParts.parse(url);
        if (parts.isPresent()) {
            host = parts.get().host();
            port = parts.get().port();
            database = parts.get().database();
        }
        SshSettings ssh = SshSettings.NONE;
        for (Element holder : local == null ? List.of(e) : List.of(e, local)) {
            Element s = first(holder, "ssh-properties");
            if (s != null && "true".equalsIgnoreCase(child(s, "enabled"))) {
                String sshHost = child(s, "proxy-host");
                if (sshHost.isEmpty()) {
                    notes.add(Explanation.of(ImportProblem.JETBRAINS_SEPARATE_TUNNEL));
                } else {
                    String auth = child(s, "auth-type").toUpperCase(Locale.ROOT);
                    SshSettings.SshAuth a = auth.contains("KEY") ? SshSettings.SshAuth.KEY
                            : auth.contains("OPEN_SSH") || auth.contains("AGENT") ? SshSettings.SshAuth.AGENT
                                    : SshSettings.SshAuth.PASSWORD;
                    ssh = new SshSettings(true, sshHost, port(child(s, "port")), child(s, "user"), a,
                            child(s, "key-file"), false);
                    notes.add(Explanation.of(ImportProblem.SSH_SECRET));
                }
            }
        }
        return new ImportedConnection(name.isEmpty() ? e.getAttribute("uuid") : name, "", hint, host, port,
                database, user, url, ClearSecrets.withoutSecretProperties(props), child(e, "group-name"), ssh,
                notes, null);
    }

    private static String key(Element e) {
        String uuid = e.getAttribute("uuid").strip();
        return uuid.isEmpty() ? "name:" + e.getAttribute("name").strip() : uuid;
    }

    /** Il testo del primo figlio diretto con quel nome, vuoto se non c'è. */
    private static String child(Element e, String tag) {
        Element c = first(e, tag);
        return c == null ? "" : c.getTextContent().strip();
    }

    private static Element first(Element e, String tag) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && tag.equals(c.getTagName())) {
                return c;
            }
        }
        return null;
    }

    private static int port(String s) {
        try {
            int p = Integer.parseInt(s.strip());
            return p > 0 && p <= 65_535 ? p : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Il percorso del file locale accanto a {@code dataSources.xml}. */
    public static Path localFileNextTo(Path dataSources) {
        Path parent = dataSources.toAbsolutePath().getParent();
        return parent == null ? Path.of(LOCAL_FILE) : parent.resolve(LOCAL_FILE);
    }
}
