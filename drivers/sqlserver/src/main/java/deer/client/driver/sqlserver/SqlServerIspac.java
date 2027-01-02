package deer.client.driver.sqlserver;

import deer.client.db.catalog.CatalogSql;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/** I parametri dichiarati in un file .ispac e il confronto con quelli già distribuiti. */
final class SqlServerIspac {

    private static final String SSIS = "www.microsoft.com/SqlServer/SSIS";
    private static final String BOOLEAN = "3";
    private static final int MAX_ENTRY = 32 << 20;

    record Parameter(String object, String name, String value, boolean sensitive) {
    }

    private SqlServerIspac() {
    }

    /** Parametri di progetto (oggetto = nome del progetto) e di pacchetto (oggetto = nome del pacchetto). */
    static List<Parameter> parameters(byte[] ispac, String project) {
        List<Parameter> out = new ArrayList<>();
        boolean manifest = false;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(ispac))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String file = URLDecoder.decode(entry.getName().replace("+", "%2B"), StandardCharsets.UTF_8);
                if (file.equals("Project.params")) {
                    read(parse(zip.readNBytes(MAX_ENTRY)).getDocumentElement(), project, out);
                } else if (file.equals("@Project.manifest")) {
                    manifest = true;
                    var document = parse(zip.readNBytes(MAX_ENTRY));
                    // I parametri dei gestori di connessione del progetto e quelli dei pacchetti.
                    NodeList connections = document.getElementsByTagNameNS(SSIS, "ProjectConnectionParameters");
                    for (int i = 0; i < connections.getLength(); i++) {
                        read((Element) connections.item(i), project, out);
                    }
                    NodeList packages = document.getElementsByTagNameNS(SSIS, "PackageMetaData");
                    for (int i = 0; i < packages.getLength(); i++) {
                        Element one = (Element) packages.item(i);
                        read(one, one.getAttributeNS(SSIS, "Name"), out);
                    }
                }
            }
        } catch (IOException | SAXException | ParserConfigurationException e) {
            throw new IllegalArgumentException(".ispac: " + e.getMessage(), e);
        }
        if (!manifest) {
            throw new IllegalArgumentException(".ispac: @Project.manifest");
        }
        return out;
    }

    private static org.w3c.dom.Document parse(byte[] xml)
            throws ParserConfigurationException, SAXException, IOException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    private static void read(Element within, String object, List<Parameter> out) {
        NodeList parameters = within.getElementsByTagNameNS(SSIS, "Parameter");
        for (int i = 0; i < parameters.getLength(); i++) {
            Element parameter = (Element) parameters.item(i);
            String value = "";
            String type = "";
            boolean sensitive = false;
            NodeList properties = parameter.getElementsByTagNameNS(SSIS, "Property");
            for (int j = 0; j < properties.getLength(); j++) {
                Element property = (Element) properties.item(j);
                switch (property.getAttributeNS(SSIS, "Name")) {
                    case "Value" -> value = property.getTextContent();
                    case "DataType" -> type = property.getTextContent().strip();
                    case "Sensitive" -> sensitive = truth(property.getTextContent());
                    default -> { }
                }
            }
            if (type.equals(BOOLEAN)) {
                value = truth(value) ? "1" : "0";
            }
            // Il valore di un parametro sensibile non si tiene neppure in memoria.
            out.add(new Parameter(object, parameter.getAttributeNS(SSIS, "Name"), sensitive ? "********" : value,
                    sensitive));
        }
    }

    private static boolean truth(String text) {
        return text.strip().equals("1") || text.strip().equalsIgnoreCase("true");
    }

    /** Solo le differenze: aggiunti, tolti e cambiati rispetto al progetto distribuito. */
    static String differences(String hex, String folder, String project) {
        List<Parameter> file = parameters(HexFormat.of().parseHex(hex), project);
        StringBuilder values = new StringBuilder();
        for (Parameter p : file) {
            values.append(values.isEmpty() ? "" : ",\n").append('(').append(n(p.object())).append(", ")
                    .append(n(p.name())).append(", ").append(n(p.value())).append(", ")
                    .append(p.sensitive() ? 1 : 0).append(')');
        }
        String f = values.isEmpty() ? "SELECT N'' AS o, N'' AS p, N'' AS v, 0 AS s WHERE 1 = 0"
                : "SELECT * FROM (VALUES\n" + values + ") v(o, p, v, s)";
        return "WITH f AS (" + f + "),\ns AS (SELECT x.object_name AS o, x.parameter_name AS p,"
                + " CASE WHEN x.sensitive = 1 THEN N'********' ELSE CAST(x.design_default_value AS nvarchar(4000))"
                + " END AS v, x.sensitive AS s FROM SSISDB.catalog.object_parameters x"
                + " JOIN SSISDB.catalog.projects pr ON pr.project_id = x.project_id"
                + " JOIN SSISDB.catalog.folders fo ON fo.folder_id = pr.folder_id WHERE fo.name = " + n(folder)
                + " AND pr.name = " + n(project) + ")\nSELECT CASE WHEN s.p IS NULL THEN 'added' WHEN f.p IS NULL"
                + " THEN 'removed' ELSE 'changed' END AS change, COALESCE(f.o, s.o) AS object_name,"
                + " COALESCE(f.p, s.p) AS parameter_name, s.v AS server_value, f.v AS file_value\n"
                + "FROM f FULL JOIN s ON f.o = s.o COLLATE DATABASE_DEFAULT AND f.p = s.p COLLATE DATABASE_DEFAULT\n"
                + "WHERE s.p IS NULL OR f.p IS NULL OR f.s <> s.s"
                + " OR ISNULL(f.v, N'') <> ISNULL(s.v, N'') COLLATE DATABASE_DEFAULT\nORDER BY 2, 3";
    }

    private static String n(String text) {
        return "N" + CatalogSql.literal(text);
    }
}
