package deer.client.app.widgets;

import java.io.StringReader;
import java.io.StringWriter;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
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
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * Indenta un documento XML con il transformer del JDK. Per sicurezza non
 * accetta DTD ({@code <!DOCTYPE>}) e non risolve entità esterne né
 * XInclude: un valore letto dal database non apre mai file o URL.
 */
public final class XmlFormatter {
    private XmlFormatter() {}

    /**
     * Riscrive l'XML indentato di {@code indent} spazi per livello. La
     * dichiarazione {@code <?xml ...?>} resta solo se c'era.
     * Un documento con contenuto misto conserva il testo originale.
     *
     * @throws IllegalArgumentException se il testo non è XML ben formato o
     *     contiene una DTD
     */
    public static String format(String xml, int indent) {
        Document doc = parse(xml);
        if (hasMixedContent(doc.getDocumentElement())) {
            return xml;
        }
        stripWhitespace(doc.getDocumentElement(), false);
        try {
            TransformerFactory tf = TransformerFactory.newInstance();
            tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            Transformer t = tf.newTransformer();
            t.setOutputProperty(OutputKeys.INDENT, "yes");
            t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", String.valueOf(Math.max(0, indent)));
            boolean declaration = xml.stripLeading().startsWith("<?xml");
            t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, declaration ? "no" : "yes");
            if (declaration) {
                doc.setXmlStandalone(true);
            }
            StringWriter w = new StringWriter(xml.length() + 64);
            t.transform(new DOMSource(doc), new StreamResult(w));
            String s = w.toString();
            if (declaration) {
                // Il transformer non va a capo dopo la dichiarazione.
                s = s.replaceFirst("^(<\\?xml[^>]*\\?>)(?!\\R)", "$1" + System.lineSeparator());
            }
            return s.strip().replace("\r\n", "\n");
        } catch (TransformerException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    /** Vero se il testo è XML ben formato (senza DTD). */
    public static boolean isWellFormed(String xml) {
        try {
            parse(xml);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(SILENT);
            b.setEntityResolver((publicId, systemId) -> {
                throw new SAXException("Entità esterne non ammesse");
            });
            return b.parse(new InputSource(new StringReader(xml)));
        } catch (ParserConfigurationException | SAXException | java.io.IOException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    /** Vero quando il testo e altri nodi convivono nello stesso elemento. */
    private static boolean hasMixedContent(Node element) {
        boolean text = false;
        boolean markup = false;
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            switch (child.getNodeType()) {
                case Node.TEXT_NODE -> text |= child.getNodeValue().chars()
                        .anyMatch(c -> c != ' ' && c != '\t' && c != '\r' && c != '\n');
                case Node.CDATA_SECTION_NODE -> text = true;
                default -> {
                    markup = true;
                    if (child.getNodeType() == Node.ELEMENT_NODE && hasMixedContent(child)) {
                        return true;
                    }
                }
            }
            if (text && markup) {
                return true;
            }
        }
        return false;
    }

    /** Toglie i nodi di solo spazio dove {@code xml:space} permette l'indentazione. */
    private static void stripWhitespace(Element node, boolean inheritedPreserve) {
        boolean preserve = switch (node.getAttributeNS(XMLConstants.XML_NS_URI, "space")) {
            case "preserve" -> true;
            case "default" -> false;
            default -> inheritedPreserve;
        };
        NodeList children = node.getChildNodes();
        for (int i = children.getLength() - 1; i >= 0; i--) {
            Node child = children.item(i);
            if (!preserve && child.getNodeType() == Node.TEXT_NODE && child.getTextContent().isBlank()) {
                node.removeChild(child);
            } else if (child instanceof Element element) {
                stripWhitespace(element, preserve);
            }
        }
    }

    private static final ErrorHandler SILENT = new ErrorHandler() {
        @Override
        public void warning(SAXParseException e) {
            // gli avvisi non interessano
        }

        @Override
        public void error(SAXParseException e) throws SAXException {
            throw e;
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            throw e;
        }
    };
}
