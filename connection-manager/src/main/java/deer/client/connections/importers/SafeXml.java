package deer.client.connections.importers;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.StringReader;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * Il parser XML del JDK chiuso agli attacchi XXE: niente DOCTYPE, niente
 * entità esterne, niente DTD o schemi da fuori, niente XInclude. Un file che
 * dichiara un DOCTYPE si rifiuta.
 *
 * <p>L'errore dice dove si è fermata la lettura, non il messaggio del parser né la sua causa: possono
 * riportare pezzi del file, per esempio di una password scritta in un URL.
 */
final class SafeXml {
    private SafeXml() {}

    static Document parse(String content) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            f.setNamespaceAware(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setEntityResolver((publicId, systemId) -> {
                throw new SAXException("Entità esterna rifiutata");
            });
            b.setErrorHandler(new ErrorHandler() {
                @Override
                public void warning(SAXParseException e) {
                    // Gli avvisi non fermano la lettura e non si stampano.
                }

                @Override
                public void error(SAXParseException e) throws SAXException {
                    throw e;
                }

                @Override
                public void fatalError(SAXParseException e) throws SAXException {
                    throw e;
                }
            });
            return b.parse(new InputSource(new StringReader(content)));
        } catch (ParserConfigurationException e) {
            throw new ExplainedIOException(Explanation.of(ImportProblem.XML_NO_PARSER), e);
        } catch (SAXException e) {
            throw new ExplainedIOException(unreadable(content, e));
        }
    }

    private static Explanation unreadable(String content, SAXException e) {
        if (content.contains("<!DOCTYPE")) {
            return Explanation.of(ImportProblem.XML_DOCTYPE);
        }
        return e instanceof SAXParseException p && p.getLineNumber() > 0
                ? Explanation.of(ImportProblem.XML_UNREADABLE_AT, p.getLineNumber(), p.getColumnNumber())
                : Explanation.of(ImportProblem.XML_UNREADABLE);
    }
}
