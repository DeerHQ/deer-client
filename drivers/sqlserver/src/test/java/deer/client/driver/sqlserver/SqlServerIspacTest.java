package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class SqlServerIspacTest {

    private static final String NS = "xmlns:SSIS=\"www.microsoft.com/SqlServer/SSIS\"";

    private static String parameter(String name, String value, String type, String sensitive) {
        return "<SSIS:Parameter SSIS:Name=\"" + name + "\"><SSIS:Properties><SSIS:Property SSIS:Name=\"Value\">"
                + value + "</SSIS:Property><SSIS:Property SSIS:Name=\"DataType\">" + type
                + "</SSIS:Property><SSIS:Property SSIS:Name=\"Sensitive\">" + sensitive
                + "</SSIS:Property></SSIS:Properties></SSIS:Parameter>";
    }

    @Test
    void leggeIParametriETaceQuelliSensibili() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("Project.params"));
            zip.write(("<SSIS:Parameters " + NS + ">" + parameter("pwd", "segreto", "18", "1")
                    + "</SSIS:Parameters>").getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("@Project.manifest"));
            zip.write(("<SSIS:Project " + NS + "><SSIS:PackageMetaData SSIS:Name=\"a.dtsx\">"
                    + parameter("attivo", "True", "3", "0") + "</SSIS:PackageMetaData></SSIS:Project>")
                    .getBytes(StandardCharsets.UTF_8));
        }
        var all = SqlServerIspac.parameters(bytes.toByteArray(), "p");
        assertEquals("[Parameter[object=p, name=pwd, value=********, sensitive=true], "
                + "Parameter[object=a.dtsx, name=attivo, value=1, sensitive=false]]", all.toString());
    }
}
