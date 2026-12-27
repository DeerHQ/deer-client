package deer.client.transfer.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

class FileDiMigrazioneTest {
    private static final MigrationFiles.Migration M = new MigrationFiles.Migration(List.of(
            "CREATE TABLE \"a\" (\n  \"id\" INTEGER\n)", "-- DROP TABLE \"b\";",
            "ALTER TABLE \"c\" ADD \"x\" VARCHAR(10) DEFAULT ']]>'"), "Allinea lo schema: più colonne",
            "deer", "20261212-1");

    @Test
    void laVersioneFlywaySegueQuelleDellaCartella(@TempDir Path dir) throws Exception {
        assertEquals("V1__allinea_lo_schema_piu_colonne.sql", MigrationFiles.flywayName(dir, M.description()));
        Files.writeString(dir.resolve("V3__vecchia.sql"), "");
        Files.writeString(dir.resolve("V10_1__altra.sql"), "");
        Files.writeString(dir.resolve("R__ripetibile.sql"), "");
        Path f = MigrationFiles.write(dir, MigrationFiles.Format.FLYWAY, M, "x");
        assertEquals("V11__allinea_lo_schema_piu_colonne.sql", f.getFileName().toString());
        String text = Files.readString(f);
        assertTrue(text.contains("CREATE TABLE \"a\" (\n  \"id\" INTEGER\n);"), text);
        assertTrue(text.contains("-- DROP TABLE \"b\"\n"), text);
    }

    @Test
    void ilChangelogXmlEValidoETieneLIstruzioniIntere() throws Exception {
        String xml = MigrationFiles.liquibaseXml(M);
        var f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = f.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        assertEquals("databaseChangeLog", doc.getDocumentElement().getNodeName());
        var sql = doc.getElementsByTagName("sql");
        assertEquals(2, sql.getLength());
        assertEquals("ALTER TABLE \"c\" ADD \"x\" VARCHAR(10) DEFAULT ']]>'", sql.item(1).getTextContent());
        assertEquals("deer", ((org.w3c.dom.Element) doc.getElementsByTagName("changeSet").item(0))
                .getAttribute("author"));
    }

    @Test
    void ilChangelogYamlUsaBlocchiLetterali() {
        String yaml = MigrationFiles.liquibaseYaml(M);
        assertTrue(yaml.startsWith("databaseChangeLog:\n  - changeSet:\n      id: \"20261212-1\"\n"), yaml);
        assertTrue(yaml.contains("            sql: |-\n              CREATE TABLE \"a\" (\n                \"id\" INTEGER\n"
                + "              )\n"), yaml);
        assertTrue(yaml.contains("        # DROP TABLE \"b\"\n"), yaml);
    }

    @Test
    void unFileEsistenteNonSiSovrascrive(@TempDir Path dir) throws Exception {
        MigrationFiles.write(dir, MigrationFiles.Format.LIQUIBASE_XML, M, "s");
        assertThrows(FileAlreadyExistsException.class,
                () -> MigrationFiles.write(dir, MigrationFiles.Format.LIQUIBASE_XML, M, "s"));
        assertTrue(Files.exists(dir.resolve("s_allinea_lo_schema_piu_colonne.xml")));
    }
}
