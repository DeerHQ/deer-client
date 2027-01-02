package deer.client.app.sqleditor;

import deer.client.app.features.SqlTemplate;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/** I file {@code .snippet} in XML, con i segnaposto {@code $Nome$} convertiti in quelli dell'app. */
final class SnippetXml {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$([A-Za-z_][A-Za-z0-9_]*)\\$");

    private SnippetXml() {}

    static List<SqlTemplate> parse(String xml) throws IOException {
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            doc = f.newDocumentBuilder().parse(new InputSource(new StringReader(xml.replace("\uFEFF", ""))));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(e.getMessage(), e);
        }
        List<SqlTemplate> out = new ArrayList<>();
        NodeList snippets = doc.getElementsByTagName("CodeSnippet");
        for (int i = 0; i < snippets.getLength(); i++) {
            Element s = (Element) snippets.item(i);
            Map<String, String> defaults = new HashMap<>();
            for (String tag : List.of("Literal", "Object")) {
                NodeList declared = s.getElementsByTagName(tag);
                for (int j = 0; j < declared.getLength(); j++) {
                    Element d = (Element) declared.item(j);
                    defaults.put(text(d, "ID"), text(d, "Default"));
                }
            }
            String title = text(s, "Title");
            String code = text(s, "Code");
            if (!title.isBlank() && !code.isBlank()) {
                out.add(new SqlTemplate(title, text(s, "Description"), convert(code.strip(), defaults)));
            }
        }
        return out;
    }

    static String convert(String code, Map<String, String> defaults) {
        Matcher m = PLACEHOLDER.matcher(code);
        StringBuilder out = new StringBuilder();
        int from = 0;
        while (m.find()) {
            out.append(code.substring(from, m.start()).replace("$", "$$"));
            String id = m.group(1);
            if (id.equals("end")) {
                out.append("${cursor}");
            } else if (defaults.containsKey(id)) {
                out.append("${").append(id).append(':').append(defaults.get(id)).append('}');
            } else if (!id.startsWith("selected") && !id.equals("selectionstart")) {
                out.append("$$").append(id).append("$$");
            }
            from = m.end();
        }
        return out.append(code.substring(from).replace("$", "$$")).toString();
    }

    private static String text(Element parent, String tag) {
        NodeList found = parent.getElementsByTagName(tag);
        return found.getLength() == 0 ? "" : found.item(0).getTextContent().strip();
    }
}
