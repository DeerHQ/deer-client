package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** Il dataset XML piatto di DbUnit: un elemento per riga con il nome della tabella, NULL come attributo assente. */
class DbUnitExportTest {

    @Test
    void ogniRigaEUnElementoConIlNomeDellaTabellaENullNonHaAttributo() throws Exception {
        String xml = Samples.export(ExportFormat.DBUNIT, ExportOptions.defaults().withTableName("main.ordini"));
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(
                java.nio.charset.StandardCharsets.UTF_8)));
        Element root = doc.getDocumentElement();
        assertEquals("dataset", root.getTagName());
        var rows = root.getElementsByTagName("main.ordini");
        assertEquals(2, rows.getLength());
        Element first = (Element) rows.item(0);
        assertEquals("1", first.getAttribute("id"));
        assertEquals("Rossi, \"Mario\"\nsecondo", first.getAttribute("nome"));
        assertEquals("2024-02-29", first.getAttribute("nato"));
        Element second = (Element) rows.item(1);
        assertFalse(second.hasAttribute("nome"), "NULL è l'attributo assente");
        assertTrue(second.hasAttribute("attivo"));
        assertEquals("false", second.getAttribute("attivo"));
    }

    @Test
    void iNomiNonValidiInXmlDiventanoValidi() {
        assertEquals("_2024_vendite", DbUnitWriter.xmlName("2024 vendite"));
        assertEquals("ordini.righe", DbUnitWriter.xmlName("ordini.righe"));
        assertEquals("_", DbUnitWriter.xmlName(""));
    }
}
