package deer.client.db.plan;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Un piano salvato: si riapre senza connessione.
 *
 * @param name il nome dato dall'utente
 * @param date quando è stato salvato
 * @param connection il nome della connessione
 * @param serverVersion il server che l'ha prodotto, vuoto se non si sa
 * @param sql l'istruzione
 * @param roots le operazioni
 * @param engineXml il piano XML del motore, vuoto se non c'è
 */
public record PlanFile(String name, String date, String connection, String serverVersion, String sql,
        List<PlanNode> roots, String engineXml) {

    /** Oltre questa grandezza un file non si apre. */
    public static final long MAX_BYTES = 20L * 1024 * 1024;

    private static final String ROOT = "deer-client-plan";
    private static final Pattern QUOTED = Pattern.compile("N?'(?:[^']|'')*'");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.$#:@])\\d+(?:\\.\\d+)?(?![\\w.])");
    private static final int MAX_DEPTH = 500;

    public PlanFile {
        roots = List.copyOf(roots);
    }

    /**
     * La copia senza i valori scritti nell'istruzione: stringhe e numeri diventano {@code ?},
     * nel testo e nelle proprietà. L'XML del motore, che li ripete, si toglie.
     */
    public PlanFile withoutValues() {
        Set<String> values = new LinkedHashSet<>();
        Matcher quoted = QUOTED.matcher(sql);
        while (quoted.find()) {
            String q = quoted.group();
            values.add(q.substring(q.indexOf('\'') + 1, q.length() - 1));
        }
        Matcher number = NUMBER.matcher(QUOTED.matcher(sql).replaceAll("?"));
        while (number.find()) {
            values.add(number.group());
        }
        return new PlanFile(name, date, connection, serverVersion, scrub(sql, values),
                roots.stream().map(n -> scrub(n, values)).toList(), "");
    }

    private static String scrub(String text, Set<String> values) {
        String out = QUOTED.matcher(text).replaceAll("?");
        return NUMBER.matcher(out).replaceAll(m -> values.contains(m.group()) ? "?" : m.group());
    }

    private static PlanNode scrub(PlanNode n, Set<String> values) {
        Map<String, String> properties = new LinkedHashMap<>();
        n.properties().forEach((k, v) -> properties.put(k, scrub(v, values)));
        return new PlanNode(scrub(n.operation(), values), n.object(), n.metrics(), properties,
                n.warnings().stream().map(w -> scrub(w, values)).toList(),
                n.children().stream().map(c -> scrub(c, values)).toList());
    }

    /** @return il contenuto del file */
    public String write() {
        try {
            Document doc = PlanXml.factory().newDocumentBuilder().newDocument();
            Element root = doc.createElement(ROOT);
            doc.appendChild(root);
            root.setAttribute("name", clean(name));
            root.setAttribute("date", clean(date));
            root.setAttribute("connection", clean(connection));
            root.setAttribute("server", clean(serverVersion));
            text(root, "sql", sql);
            for (PlanNode n : roots) {
                write(root, n);
            }
            if (!engineXml.isEmpty()) {
                text(root, "engine", engineXml);
            }
            Transformer t = TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            StringWriter out = new StringWriter();
            t.transform(new DOMSource(doc), new StreamResult(out));
            return out.toString();
        } catch (ParserConfigurationException | TransformerException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /**
     * Legge un file scritto da {@link #write()}.
     *
     * @param content il contenuto
     * @return il piano
     * @throws IllegalArgumentException se non è un piano valido
     */
    public static PlanFile read(String content) {
        Element root = PlanXml.parse(content).getDocumentElement();
        if (!ROOT.equals(root.getTagName())) {
            throw new IllegalArgumentException(root.getTagName());
        }
        String sql = "";
        String engine = "";
        List<PlanNode> roots = new ArrayList<>();
        for (Element e : elements(root)) {
            switch (e.getTagName()) {
                case "sql" -> sql = e.getTextContent();
                case "engine" -> engine = e.getTextContent();
                case "op" -> roots.add(read(e, 0));
                default -> { }
            }
        }
        if (roots.isEmpty()) {
            throw new IllegalArgumentException("op");
        }
        return new PlanFile(root.getAttribute("name"), root.getAttribute("date"), root.getAttribute("connection"),
                root.getAttribute("server"), sql, roots, engine);
    }

    private static void write(Element parent, PlanNode n) {
        Element e = parent.getOwnerDocument().createElement("op");
        parent.appendChild(e);
        e.setAttribute("name", clean(n.operation()));
        e.setAttribute("object", clean(n.object()));
        PlanNode.Metrics m = n.metrics();
        number(e, "cost", m.cost());
        number(e, "estimated", m.estimatedRows());
        number(e, "actual", m.actualRows());
        number(e, "executions", m.executions());
        number(e, "elapsed", m.elapsedMillis());
        number(e, "cpu", m.cpuMillis());
        number(e, "logical", m.logicalReads());
        number(e, "physical", m.physicalReads());
        number(e, "memory", m.memoryBytes());
        n.properties().forEach((k, v) -> text(e, "property", v).setAttribute("name", clean(k)));
        n.warnings().forEach(w -> text(e, "warning", w));
        n.children().forEach(c -> write(e, c));
    }

    private static PlanNode read(Element e, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("depth");
        }
        Map<String, String> properties = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        List<PlanNode> children = new ArrayList<>();
        for (Element c : elements(e)) {
            switch (c.getTagName()) {
                case "property" -> properties.put(c.getAttribute("name"), c.getTextContent());
                case "warning" -> warnings.add(c.getTextContent());
                case "op" -> children.add(read(c, depth + 1));
                default -> { }
            }
        }
        return new PlanNode(e.getAttribute("name"), e.getAttribute("object"),
                new PlanNode.Metrics(number(e, "cost"), number(e, "estimated"), number(e, "actual"),
                        number(e, "executions"), number(e, "elapsed"), number(e, "cpu"), number(e, "logical"),
                        number(e, "physical"), number(e, "memory")), properties, warnings, children);
    }

    private static List<Element> elements(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element e) {
                out.add(e);
            }
        }
        return out;
    }

    private static Element text(Element parent, String tag, String value) {
        Element e = parent.getOwnerDocument().createElement(tag);
        e.setTextContent(clean(value));
        parent.appendChild(e);
        return e;
    }

    /** I caratteri di controllo che XML 1.0 non ammette si tolgono. */
    private static String clean(String s) {
        return s.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");
    }

    private static void number(Element e, String name, Double value) {
        if (value != null) {
            e.setAttribute(name, value.toString());
        }
    }

    private static Double number(Element e, String name) {
        return e.hasAttribute(name) ? Double.valueOf(e.getAttribute(name)) : null;
    }
}
