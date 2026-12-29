package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ColumnDef;
import deer.client.transfer.CsvReader;
import deer.client.transfer.ImportType;
import deer.client.transfer.JsonRecordReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La finestra d'importazione sceglie il lettore secondo l'estensione del file. */
class ImportFormatiFileTest {

    @Test
    void ilTipoDiFileDipendeDallEstensione() {
        assertEquals("xlsx", ImportCsvDialog.kindOf(Path.of("Vendite.XLSX")));
        assertEquals("json", ImportCsvDialog.kindOf(Path.of("dati.json")));
        assertEquals("csv", ImportCsvDialog.kindOf(Path.of("dati.tsv")));
        assertEquals("xml", ImportCsvDialog.kindOf(Path.of("Clienti.XML")));
        assertEquals("parquet", ImportCsvDialog.kindOf(Path.of("vendite.parquet")));
    }

    @Test
    void unArraySiScriveTraGraffeDoveCèChiLeLegge() {
        assertEquals(ImportType.ARRAY, type(Types.ARRAY, "_text"));
        assertEquals(ImportType.ARRAY, type(Types.ARRAY, "\"altro\".\"_umore\""), "un tipo di un altro schema");
        assertEquals(ImportType.TEXT, type(Types.ARRAY, "\"_altro\".\"umori\""), "conta il nome, non lo schema");
        assertEquals(ImportType.TEXT, type(Types.ARRAY, "Array(String)"), "ClickHouse vuole le parentesi quadre");
        assertEquals(ImportType.ARRAY, ImportCsvDialog.typeOf(column(Types.ARRAY, "CHARACTER VARYING ARRAY"),
                plugin("h2")), "le graffe le leggiamo noi");
        assertEquals(ImportType.TEXT, type(Types.VARCHAR, "umore"));
        assertEquals(ImportType.TEXT, type(Types.BINARY, "bytea"));
        assertEquals(ImportType.TEXT, type(Types.OTHER, "jsonb"));
    }

    private static ImportType type(int jdbcType, String name) {
        return ImportCsvDialog.typeOf(column(jdbcType, name), plugin("generic"));
    }

    private static ColumnDef column(int jdbcType, String name) {
        return new ColumnDef("c", name, jdbcType, 0, 0, true, null, false, "", 1);
    }

    private static deer.client.db.DatabasePlugin plugin(String id) {
        return deer.client.engine.PluginRegistry.load().byId(id).orElseThrow();
    }

    @Test
    void unFileXmlSiLeggeConLElementoRipetutoComeRiga(@TempDir Path dir) throws Exception {
        Path xml = Files.writeString(dir.resolve("d.xml"), "<r><p id=\"1\"><n>Ada</n></p><p id=\"2\"/></r>");
        try (var r = ImportCsvDialog.open(null, xml, null, "p", null)) {
            assertEquals(deer.client.transfer.XmlRecordReader.class, r.getClass());
            assertEquals(List.of("id", "n"), r.next());
            assertEquals(List.of("1", "Ada"), r.next());
        }
    }

    @Test
    void unFileJsonSiLeggeComeRecordConIntestazione(@TempDir Path dir) throws Exception {
        Path json = Files.writeString(dir.resolve("d.json"), "[{\"id\":1,\"nome\":\"Ada\"},{\"id\":2}]");
        try (var r = ImportCsvDialog.open(null, json, null, null, null)) {
            assertEquals(JsonRecordReader.class, r.getClass());
            assertEquals(List.of("id", "nome"), r.next());
            assertEquals(List.of("1", "Ada"), r.next());
        }
        Path csv = Files.writeString(dir.resolve("d.csv"), "a;b\n1;2\n");
        try (var r = ImportCsvDialog.open(null, csv, null, null, null)) {
            assertEquals(CsvReader.class, r.getClass());
            assertEquals(List.of("a", "b"), r.next());
        }
    }

    /** Il menu porta la posizione: due colonne con lo stesso nome non si scambiano. */
    @Test
    void leColonneOmonimeSiDistinguonoPerPosizione() {
        var columns = ImportCsvDialog.fileColumns(List.of("nome", "nome ", "—", "", "id"));
        assertEquals(List.of(-1, 0, 1, 2, 3, 4), columns.stream().map(ImportCsvDialog.FileColumn::index).toList());
        assertEquals(6, columns.stream().map(c -> c.label().strip()).distinct().count(), columns.toString());
        assertEquals("—", columns.getFirst().label());
        assertEquals("id", columns.getLast().label());
        assertEquals(List.of("nome"), ImportCsvDialog.repeatedNames(List.of("nome", "nome ", "—", "", "", "id")));
    }
}
