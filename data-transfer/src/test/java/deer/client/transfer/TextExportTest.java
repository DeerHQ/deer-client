package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class TextExportTest {

    @Test
    void ilCsvSegueRfc4180ConBomECrlfComeLExportDellaTabella() throws Exception {
        String csv = Samples.export(ExportFormat.CSV, ExportOptions.defaults());

        assertEquals("\uFEFFid,nome,prezzo,attivo,nato,creato,dati,note\r\n"
                + "1,\"Rossi, \"\"Mario\"\"\nsecondo\",12.50,true,2024-02-29,2024-03-01T10:15:30.5,0x0aff,"
                + "àè ✓ 😀 | <b>&</b> l'apice\r\n"
                + "9007199254740993,,1.5,false,1999-12-31,NaN,,tab\tqui\u0001controllo\r\n", csv);
    }

    @Test
    void ilCsvRispettaDelimitatoreTestoPerNullEIntestazione() throws Exception {
        ExportOptions options = ExportOptions.defaults().withDelimiter(';').withNullText("NULL").withHeader(false)
                .withBom(false);
        String csv = Samples.export(ExportFormat.CSV, options);

        assertTrue(csv.startsWith("1;\"Rossi, \"\"Mario\"\"\nsecondo\";12.50;"), csv);
        assertTrue(csv.contains("\r\n9007199254740993;NULL;1.5;false;1999-12-31;NaN;NULL;"), csv);
    }

    @Test
    void ilTsvRacchiudeIValoriConTabulazioni() throws Exception {
        String tsv = Samples.export(ExportFormat.TSV, ExportOptions.defaults().withBom(false));

        assertTrue(tsv.startsWith("id\tnome\tprezzo\t"), tsv);
        assertTrue(tsv.endsWith("\t\"tab\tqui\u0001controllo\"\r\n"), tsv);
    }

    @Test
    void ilCsvInUnaCodificaNonUnicodeNonHaBom() throws Exception {
        byte[] bytes = Samples.exportBytes(ExportFormat.CSV,
                ExportOptions.defaults().withCharset(StandardCharsets.ISO_8859_1));

        assertEquals('i', bytes[0]);
    }

    @Test
    void ilJsonHaNumeriEBooleanNativiNullEStringheConEscapeCompleto() throws Exception {
        String json = Samples.export(ExportFormat.JSON, ExportOptions.defaults());

        assertEquals("[\n"
                + "  {\"id\":1,\"nome\":\"Rossi, \\\"Mario\\\"\\nsecondo\",\"prezzo\":12.50,\"attivo\":true,"
                + "\"nato\":\"2024-02-29\",\"creato\":\"2024-03-01T10:15:30.5\",\"dati\":\"0x0aff\","
                + "\"note\":\"àè ✓ 😀 | <b>&</b> l'apice\"},\n"
                + "  {\"id\":9007199254740993,\"nome\":null,\"prezzo\":1.5,\"attivo\":false,"
                + "\"nato\":\"1999-12-31\",\"creato\":\"NaN\",\"dati\":null,"
                + "\"note\":\"tab\\tqui\\u0001controllo\"}\n"
                + "]\n", json);
    }

    @Test
    void ilJsonInAsciiScriveIlRestoComeSequenzeUnicode() throws Exception {
        String json = Samples.export(ExportFormat.JSON, ExportOptions.defaults().withCharset(StandardCharsets.US_ASCII));

        assertTrue(json.contains("\"note\":\"\\u00e0\\u00e8 \\u2713 \\ud83d\\ude00 |"), json);
    }

    @Test
    void ilJsonSenzaIntestazioneScriveArrayENomiDoppiDiventanoUnici() throws Exception {
        List<ColumnInfo> columns = List.of(new ColumnInfo("id", "INT", Types.INTEGER),
                new ColumnInfo("id", "INT", Types.INTEGER));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.JSON_LINES, bytes, ExportOptions.defaults())) {
            w.start(columns);
            w.row(List.of(1, 2));
            w.end();
        }
        assertEquals("{\"id\":1,\"id_2\":2}\n", Samples.utf8(bytes.toByteArray()));

        bytes.reset();
        try (RowWriter w = Exporters.open(ExportFormat.JSON, bytes, ExportOptions.defaults().withHeader(false))) {
            w.start(columns);
            w.row(List.of(1, 2));
            w.end();
        }
        assertEquals("[\n  [1,2]\n]\n", Samples.utf8(bytes.toByteArray()));
    }

    @Test
    void jsonLinesScriveUnOggettoPerRiga() throws Exception {
        String lines = Samples.export(ExportFormat.JSON_LINES, ExportOptions.defaults());

        String[] parts = lines.split("\n");
        assertEquals(2, parts.length);
        assertTrue(parts[0].startsWith("{\"id\":1,"), parts[0]);
        assertTrue(parts[1].startsWith("{\"id\":9007199254740993,\"nome\":null,"), parts[1]);
    }

    @Test
    void unJsonVuotoEUnArrayVuoto() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.JSON, bytes, ExportOptions.defaults())) {
            w.start(Samples.COLUMNS);
            w.end();
        }
        assertEquals("[]\n", Samples.utf8(bytes.toByteArray()));
    }

    @Test
    void lInsertSqlHaLetteraliCorretti() throws Exception {
        String sql = Samples.export(ExportFormat.SQL_INSERT, ExportOptions.defaults().withTableName("clienti"));

        assertEquals("INSERT INTO \"clienti\" (\"id\", \"nome\", \"prezzo\", \"attivo\", \"nato\", \"creato\", \"dati\", \"note\")"
                + " VALUES (1, 'Rossi, \"Mario\"\nsecondo', 12.50, TRUE, '2024-02-29', '2024-03-01T10:15:30.5', X'0AFF',"
                + " 'àè ✓ 😀 | <b>&</b> l''apice');\n"
                + "INSERT INTO \"clienti\" (\"id\", \"nome\", \"prezzo\", \"attivo\", \"nato\", \"creato\", \"dati\", \"note\")"
                + " VALUES (9007199254740993, NULL, 1.5, FALSE, '1999-12-31', 'NaN', NULL, 'tab\tqui\u0001controllo');\n",
                sql);
    }

    @Test
    void lInsertSqlRaggruppaLeRigheEUsaIlQuotingDelChiamante() throws Exception {
        ExportOptions options = ExportOptions.defaults().withBatchSize(2).withHeader(false)
                .withQuoteIdentifier(n -> "`" + n + "`");
        String sql = Samples.export(ExportFormat.SQL_INSERT, options);

        assertTrue(sql.startsWith("INSERT INTO `risultato` VALUES\n  (1, "), sql);
        assertTrue(sql.contains("),\n  (9007199254740993, NULL"), sql);
        assertEquals(1, sql.split(";\n").length);
    }

    @Test
    void iBooleaniNegliInsertHannoIlLetteraleDelMotore() throws Exception {
        String sql = Samples.export(ExportFormat.SQL_INSERT,
                ExportOptions.defaults().withBooleanLiteral(b -> b ? "1" : "0"));
        assertTrue(sql.contains(" 12.50, 1, '2024-02-29'"), sql);
        assertTrue(sql.contains(" 1.5, 0, '1999-12-31'"), sql);
    }

    @Test
    void unBinarioTroppoLungoVaInUnBloccoDaSolo() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, bytes, ExportOptions.defaults().withTableName("t")
                .withBatchSize(100).withLongBinaries(new deer.client.db.LongBinaries() {
            @Override
            public boolean tooLong(byte[] value) {
                return value.length > 1;
            }

            @Override
            public String name(int index) {
                return "b" + index;
            }

            @Override
            public String block(List<byte[]> values, String statement) {
                return "[" + values.size() + " " + statement + "]";
            }

            @Override
            public String terminator() {
                return "\n/";
            }
        }))) {
            w.start(List.of(new ColumnInfo("d", "BLOB", Types.BLOB)));
            for (int length : new int[] {1, 1, 2, 1}) {
                w.row(List.of(new byte[length]));
            }
            w.end();
        }
        assertEquals("INSERT INTO \"t\" (\"d\") VALUES\n  (X'00'),\n  (X'00');\n"
                + "[1 INSERT INTO \"t\" (\"d\") VALUES (b0)]\n/\n"
                + "INSERT INTO \"t\" (\"d\") VALUES (X'00');\n", Samples.utf8(bytes.toByteArray()));
    }

    private static String inserts(int batch, Object... values) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, bytes, ExportOptions.defaults().withTableName("t")
                .withBatchSize(batch).withBinaryLiteral(b -> "0x" + java.util.HexFormat.of().formatHex(b)))) {
            w.start(List.of(new ColumnInfo("d", "BYTEA", Types.BINARY)));
            for (Object v : values) {
                w.row(java.util.Arrays.asList(v));
            }
            w.end();
        }
        return Samples.utf8(bytes.toByteArray());
    }

    @Test
    void iBinariNegliInsertHannoIlLetteraleDelMotore() throws Exception {
        assertEquals("INSERT INTO \"t\" (\"d\") VALUES\n  (0xdead),\n  (NULL),\n  (0x);\n"
                + "INSERT INTO \"t\" (\"d\") VALUES (0x01);\n",
                inserts(3, new byte[] {(byte) 0xde, (byte) 0xad}, null, new byte[0], new byte[] {1}));
        assertEquals("", inserts(3));
    }

    @Test
    void unBinarioGrandeChiudeLIstruzionePrimaDelleCentoRighe() throws Exception {
        byte[] big = new byte[SqlInsertWriter.MAX_LENGTH / 2];
        String[] statements = inserts(100, new byte[] {1}, big, big, new byte[] {2}).split(";\n");
        assertEquals(3, statements.length);
        assertTrue(statements[0].startsWith("INSERT INTO \"t\" (\"d\") VALUES\n  (0x01),\n  (0x0000"));
        assertTrue(statements[1].startsWith("INSERT INTO \"t\" (\"d\") VALUES (0x0000"));
        assertEquals("INSERT INTO \"t\" (\"d\") VALUES (0x02)", statements[2]);
    }

    @Test
    void unBinarioCheNonStaInUnaCellaDiExcelSiRifiuta() throws Exception {
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, new ByteArrayOutputStream(), ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("d", "BYTEA", Types.BINARY)));
            w.row(List.of(new byte[16_382]));
            // Già alla riga: le prime si tengono da parte, e intere peserebbero sulla memoria.
            var e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> w.row(List.of(new byte[16_383])));
            assertTrue(e.getMessage().contains("«d»"), e.getMessage());
        }
    }

    @Test
    void ilMarkdownEscapaLeBarreEGliACapo() throws Exception {
        String md = Samples.export(ExportFormat.MARKDOWN, ExportOptions.defaults().withNullText("NULL"));

        String[] lines = md.split("\n");
        assertEquals(4, lines.length, md);
        assertEquals("| id | nome | prezzo | attivo | nato | creato | dati | note |", lines[0]);
        assertEquals("| --- | --- | --- | --- | --- | --- | --- | --- |", lines[1]);
        assertTrue(lines[2].contains("| Rossi, \"Mario\"<br>secondo |"), lines[2]);
        assertTrue(lines[2].endsWith("| àè ✓ 😀 \\| <b>&</b> l'apice |"), lines[2]);
        assertTrue(lines[3].startsWith("| 9007199254740993 | NULL | 1.5 |"), lines[3]);
    }

    @Test
    void lHtmlEUnaTabellaConGliEscape() throws Exception {
        String html = Samples.export(ExportFormat.HTML, ExportOptions.defaults().withNullText("NULL"));

        assertTrue(html.startsWith("<!DOCTYPE html>"), html);
        assertTrue(html.contains("<th>id</th><th>nome</th>"), html);
        assertTrue(html.contains("<td>Rossi, &quot;Mario&quot;\nsecondo</td>"), html);
        assertTrue(html.contains("<td>àè ✓ 😀 | &lt;b&gt;&amp;&lt;/b&gt; l&#39;apice</td>"), html);
        assertTrue(html.contains("<td class=\"num\">12.50</td>"), html);
        assertTrue(html.contains("<td class=\"null\">NULL</td>"), html);
        assertTrue(html.endsWith("</table>\n</body>\n</html>\n"), html);
    }

    /** Toglierli in silenzio renderebbe uguali due chiavi diverse. */
    @Test
    void xmlEHtmlSiFermanoSuUnCarattereCheNonSannoScrivere() throws Exception {
        for (ExportFormat format : List.of(ExportFormat.XML, ExportFormat.DBUNIT, ExportFormat.HTML)) {
            for (var bad : java.util.Map.of("AB\u0001CD", "U+0001", "riga1\u0000riga2", "U+0000", "a\uD83D", "U+D83D",
                    "\uFFFE", "U+FFFE").entrySet()) {
                try (RowWriter w = Exporters.open(format, new ByteArrayOutputStream(), ExportOptions.defaults())) {
                    w.start(List.of(new ColumnInfo("codice", "VARCHAR", Types.VARCHAR)));
                    w.row(List.of("a capo\r\n, tabulazione\t e 😀"));
                    var e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                            () -> w.row(List.of(bad.getKey())));
                    assertTrue(e.getMessage().contains("«codice»") && e.getMessage().contains(bad.getValue()),
                            format + ": " + e.getMessage());
                }
            }
        }
    }

    @Test
    void lXmlEBenFormatoEConservaIValori() throws Exception {
        byte[] bytes = Samples.exportBytes(ExportFormat.XML, ExportOptions.defaults());
        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(bytes));

        NodeList rows = doc.getDocumentElement().getElementsByTagName("riga");
        assertEquals(2, rows.getLength());
        NodeList first = ((Element) rows.item(0)).getElementsByTagName("colonna");
        assertEquals("nome", ((Element) first.item(1)).getAttribute("nome"));
        assertEquals("Rossi, \"Mario\"\nsecondo", first.item(1).getTextContent());
        assertEquals("àè ✓ 😀 | <b>&</b> l'apice", first.item(7).getTextContent());
        assertEquals("2024-03-01T10:15:30.5", first.item(5).getTextContent());
        NodeList second = ((Element) rows.item(1)).getElementsByTagName("colonna");
        assertEquals("true", ((Element) second.item(1)).getAttribute("null"));
        assertEquals("tab\tquicontrollo", second.item(7).getTextContent());
    }

    @Test
    void lXmlInLatin1UsaRiferimentiPerICaratteriFuoriCodifica() throws Exception {
        byte[] bytes = Samples.exportBytes(ExportFormat.XML, ExportOptions.defaults().withCharset(StandardCharsets.ISO_8859_1));
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("àè &#x2713; &#x1F600;"), text);

        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        assertEquals("àè ✓ 😀 | <b>&</b> l'apice",
                ((Element) doc.getElementsByTagName("riga").item(0)).getElementsByTagName("colonna").item(7).getTextContent());
    }

    @Test
    void ilFormatoDelleDateSiApplicaDoveHaSensoEAltroveRestaIso() throws Exception {
        ExportOptions options = ExportOptions.defaults().withDateFormat(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                .withBom(false);
        String csv = Samples.export(ExportFormat.CSV, options);

        assertTrue(csv.contains(",2024-02-29,01/03/2024 10:15,"), csv);
    }

    @Test
    void unaRigaConTroppiValoriEUnErrore() throws Exception {
        try (RowWriter w = Exporters.open(ExportFormat.CSV, new ByteArrayOutputStream(), ExportOptions.defaults())) {
            w.start(Samples.COLUMNS);
            assertThrows(IllegalArgumentException.class, () -> w.row(List.of(1)));
            w.end();
            assertThrows(IllegalStateException.class, () -> w.row(Samples.ROW1));
        }
    }

    @Test
    void ogniFormatoHaEstensioneENome() {
        assertEquals("risultato.xlsx", ExportFormat.XLSX.fileName("risultato"));
        assertEquals("jsonl", ExportFormat.JSON_LINES.extension());
        for (ExportFormat f : ExportFormat.values()) {
            assertFalse(f.displayName().isBlank());
        }
    }

    @Test
    void lExportSuFileScriveTutteLeRighe(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("grande.csv");
        try (RowWriter w = Exporters.open(ExportFormat.CSV, file, ExportOptions.defaults().withBom(false))) {
            w.start(List.of(new ColumnInfo("n", "INT", Types.INTEGER)));
            for (int i = 0; i < 100_000; i++) {
                w.row(Arrays.asList((Object) i));
            }
            w.end();
        }
        List<String> lines = new ArrayList<>(Files.readAllLines(file));
        assertEquals(100_001, lines.size());
        assertEquals("99999", lines.getLast());
    }

    @Test
    void insertDistingueAncheLeColonneConSuffissoGiaUsato() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, bytes, ExportOptions.defaults())) {
            ColumnInfo id = new ColumnInfo("id", "INTEGER", Types.INTEGER);
            w.start(List.of(id, new ColumnInfo("id_2", "INTEGER", Types.INTEGER), id));
            w.row(List.of(11, 22, 33));
            w.end();
        }
        assertEquals("INSERT INTO \"risultato\" (\"id\", \"id_2\", \"id_3\") VALUES (11, 22, 33);\n",
                Samples.utf8(bytes.toByteArray()));
    }

    @Test
    void insertDistingueLeMaiuscoleSoloDoveLoFaIlDatabase() throws Exception {
        List<ColumnInfo> columns = List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
                new ColumnInfo("ID", "INTEGER", Types.INTEGER));
        for (boolean sensitive : new boolean[] {false, true}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (RowWriter w = Exporters.open(ExportFormat.SQL_INSERT, bytes,
                    ExportOptions.defaults().withCaseSensitiveNames(sensitive))) {
                w.start(columns);
                w.row(List.of(11, 22));
                w.end();
            }
            assertEquals("INSERT INTO \"risultato\" (\"id\", " + (sensitive ? "\"ID\"" : "\"ID_2\"")
                    + ") VALUES (11, 22);\n", Samples.utf8(bytes.toByteArray()));
        }
    }
}
