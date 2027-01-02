package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class SqlServerSelectiveXmlTest {

    @Test
    void riscriveIPercorsiConSoloCioCheEraScritto() {
        assertEquals("CREATE SELECTIVE XML INDEX [i] ON [t] ([x])\nWITH XMLNAMESPACES (DEFAULT 'urn:a')\n"
                + "FOR ([a] = '/a' AS XQUERY 'xs:string' MAXLENGTH(20) SINGLETON,\n"
                + "    [b] = '/b' AS SQL int,\n    [c] = '/c');",
                SqlServerSelectiveXml.create(new SqlServerPlugin(), "[i] ON [t] ([x])", List.of("DEFAULT 'urn:a'"),
                        List.of(new SqlServerSelectiveXml.Path("a", "/a", false, false, "xs:string", "20", true),
                                new SqlServerSelectiveXml.Path("b", "/b", true, false, "int", null, false),
                                new SqlServerSelectiveXml.Path("c", "/c", false, false, null, null, false))));
    }
}
