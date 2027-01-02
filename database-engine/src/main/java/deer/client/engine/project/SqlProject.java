package deer.client.engine.project;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Un progetto {@code .sqlproj} letto senza strumenti esterni: i file di codice
 * che ne fanno parte e quelli elencati che non ci sono.
 *
 * @param file il file del progetto
 * @param sources i file SQL del progetto, in ordine di percorso
 * @param missing i file elencati che non esistono
 */
public record SqlProject(Path file, List<Path> sources, List<String> missing) {

    public SqlProject {
        sources = List.copyOf(sources);
        missing = List.copyOf(missing);
    }

    public Path root() {
        return file.toAbsolutePath().normalize().getParent();
    }

    /** Il nome del progetto, senza estensione. */
    public String name() {
        String n = file.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** Aggiunge all'elenco un file che il progetto, così com'è scritto, non comprenderebbe. */
    void list(Path source) throws IOException {
        if (open(file).sources().contains(source.toAbsolutePath().normalize())) {
            return;
        }
        String text = Files.readString(file);
        Matcher last = BUILD.matcher(text);
        int start = -1;
        int end = -1;
        while (last.find()) {
            start = last.start();
            end = last.end();
        }
        if (start < 0) {
            return;
        }
        // Stesso rientro della voce di prima.
        String indent = text.substring(text.lastIndexOf('\n', start) + 1, start);
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        Files.writeString(file, text.substring(0, end) + newline + (indent.isBlank() ? indent : "    ")
                + "<Build Include=\"" + item(source) + "\" />" + text.substring(end));
    }

    /** Toglie dall'elenco la voce di un file solo. */
    void unlist(Path source) throws IOException {
        String text = Files.readString(file);
        Matcher m = BUILD.matcher(text);
        String wanted = item(source);
        while (m.find()) {
            if (m.group(1).replace('/', '\\').equalsIgnoreCase(wanted)) {
                int from = text.lastIndexOf('\n', m.start()) + 1;
                int to = m.end();
                if (text.substring(from, m.start()).isBlank()) {
                    int eol = text.indexOf('\n', to);
                    to = eol >= 0 && text.substring(to, eol).isBlank() ? eol + 1 : to;
                } else {
                    from = m.start();
                }
                Files.writeString(file, text.substring(0, from) + text.substring(to));
                return;
            }
        }
    }

    private static final Pattern BUILD =
            Pattern.compile("<Build\\s+Include=\"([^\"]*)\"\\s*(?:/>|>[\\s\\S]*?</Build>)");

    private String item(Path source) {
        return root().relativize(source.toAbsolutePath().normalize()).toString().replace('/', '\\')
                .replace("&", "&amp;");
    }

    /**
     * Legge il progetto. Senza voci {@code Build}, o con un SDK, ne fanno parte
     * tutti i file SQL della cartella, meno quelli tolti o usati in altro modo.
     */
    public static SqlProject open(Path file) throws IOException {
        Document xml = xml(file);
        Path root = file.toAbsolutePath().normalize().getParent();
        List<Path> all;
        try (Stream<Path> walk = Files.walk(root)) {
            all = walk.filter(Files::isRegularFile).map(root::relativize)
                    .filter(p -> p.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".sql"))
                    .filter(p -> !p.startsWith("bin") && !p.startsWith("obj")).sorted().toList();
        }
        List<String> included = items(xml, "Build", "Include");
        boolean sdk = xml.getDocumentElement().hasAttribute("Sdk")
                || xml.getElementsByTagName("Sdk").getLength() > 0;
        List<PathMatcher> excluded = new ArrayList<>();
        for (String kind : List.of("PreDeploy", "PostDeploy", "None")) {
            items(xml, kind, "Include").forEach(i -> excluded.add(matcher(i)));
        }
        items(xml, "Build", "Remove").forEach(i -> excluded.add(matcher(i)));
        List<Path> sources = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        if (sdk || included.isEmpty()) {
            all.stream().filter(p -> excluded.stream().noneMatch(m -> m.matches(p)))
                    .forEach(p -> sources.add(root.resolve(p)));
        }
        for (String item : included) {
            if (item.indexOf('*') >= 0) {
                PathMatcher m = matcher(item);
                all.stream().filter(m::matches).map(root::resolve).forEach(sources::add);
                continue;
            }
            Path p = root.resolve(item.replace('\\', '/')).normalize();
            if (Files.isRegularFile(p)) {
                sources.add(p);
            } else {
                missing.add(item);
            }
        }
        return new SqlProject(file.toAbsolutePath().normalize(), sources.stream().distinct().sorted().toList(),
                missing);
    }

    private static PathMatcher matcher(String item) {
        // «**\x» vale anche per un file nella radice.
        String glob = item.replace('\\', '/').replace("**/", "{,**/}");
        return FileSystems.getDefault().getPathMatcher("glob:" + glob);
    }

    private static List<String> items(Document xml, String tag, String attribute) {
        NodeList nodes = xml.getElementsByTagName(tag);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            String value = ((Element) nodes.item(i)).getAttribute(attribute);
            Stream.of(value.split(";")).map(String::strip).filter(v -> !v.isEmpty()).forEach(out::add);
        }
        return out;
    }

    /** Un XML scritto da altri: senza DTD né entità esterne. */
    static Document xml(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(in);
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(file.getFileName() + ": " + e.getMessage(), e);
        }
    }
}
