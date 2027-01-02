package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class XmlaAnalyticsTest {

    @Test
    void leColonneSeguonoLoSchemaEIValoriAssentiSonoNulli() throws IOException {
        String xml = "<root xmlns=\"urn:schemas-microsoft-com:xml-analysis:rowset\""
                + " xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\" xmlns:sql=\"urn:schemas-microsoft-com:xml-sql\">"
                + "<xsd:schema><xsd:element name=\"a\" sql:field=\"[A]\"/><xsd:element name=\"b\" sql:field=\"B\"/>"
                + "</xsd:schema><row><b>città</b></row></root>";
        var table = XmlaAnalytics.table(XmlaAnalytics.parse(xml.getBytes(StandardCharsets.UTF_8)));
        assertEquals("[A]", table.columns().getFirst());
        assertNull(table.rows().getFirst().getFirst());
        assertEquals("città", table.rows().getFirst().get(1));
    }
}
