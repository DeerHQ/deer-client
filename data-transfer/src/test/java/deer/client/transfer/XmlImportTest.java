package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'import XML: un elemento ripetuto per riga, attributi e figli come colonne. */
class XmlImportTest {

    private static final String CLIENTI = """
            <?xml version="1.0" encoding="UTF-8"?>
            <archivio versione="2">
              <intestazione><creato>2024-01-01</creato></intestazione>
              <clienti>
                <cliente id="1" attivo="true"><nome>Rossi</nome><citta>Bologna</citta></cliente>
                <cliente id="2"><nome>Bianchi &amp; C.</nome><tel>051</tel><tel>052</tel></cliente>
                <cliente id="3"><nome><![CDATA[<Verdi>]]></nome><indirizzo><via>Roma</via><n>3</n></indirizzo></cliente>
              </clienti>
            </archivio>
            """;

    @Test
    void lElementoRipetutoDiventaRigaEAttributiEFigliColonne(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("clienti.xml");
        Files.writeString(file, CLIENTI);
        assertEquals("cliente", XmlRecordReader.candidates(file).getFirst().name());
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            assertEquals(List.of("id", "attivo", "nome", "citta", "tel", "indirizzo"), r.next());
            assertEquals(Arrays.asList("1", "true", "Rossi", "Bologna", null, null), r.next());
            assertEquals(Arrays.asList("2", null, "Bianchi & C.", null, "051, 052", null), r.next());
            assertEquals(Arrays.asList("3", null, "<Verdi>", null, null, "Roma 3"), r.next());
            assertEquals(3, r.lineNumber());
            assertNull(r.next());
        }
    }

    @Test
    void lePrimeRigheSiConvertonoComeGliAltriFormati(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("clienti.xml");
        Files.writeString(file, CLIENTI);
        try (XmlRecordReader r = XmlRecordReader.open(file, "cliente")) {
            List<String> header = r.next();
            CsvImportPlan plan = CsvImportPlan.propose(header, List.of("ID", "Nome"));
            ConvertedRows rows = plan.convert(r, List.of(ImportType.INTEGER, ImportType.TEXT),
                    ImportOptions.defaults());
            assertEquals(List.of(1L, "Rossi"), rows.next());
            assertEquals(List.of(2L, "Bianchi & C."), rows.next());
        }
    }

    @Test
    void unFileConUnaDtdNonApreAltriFile(@TempDir Path dir) throws Exception {
        Path secret = dir.resolve("segreto.txt");
        Files.writeString(secret, "riservato");
        Path file = dir.resolve("xxe.xml");
        Files.writeString(file, "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"" + secret.toUri()
                + "\">]><r><a><v>&x;</v></a><a><v>2</v></a></r>");
        assertThrows(IOException.class, () -> {
            try (XmlRecordReader r = XmlRecordReader.open(file)) {
                while (r.next() != null) {
                    // Legge tutto.
                }
            }
        });
    }

    /** Un testo da un milione di caratteri si rilegge intero; un file fatto di entità si rifiuta ancora. */
    @Test
    void unTestoLungoSiRileggeELeEntitaNo(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        String text = "d'à & <b>\n".repeat(100_000).strip();
        java.nio.file.Path file = dir.resolve("a.xml");
        try (RowWriter w = Exporters.open(ExportFormat.XML, file, ExportOptions.defaults())) {
            w.start(java.util.List.of(new deer.client.db.ColumnInfo("t", "TEXT", java.sql.Types.VARCHAR)));
            w.row(java.util.List.of(text));
            w.end();
        }
        try (XmlRecordReader r = XmlRecordReader.open(file, "riga")) {
            r.next();
            org.junit.jupiter.api.Assertions.assertEquals(text, r.next().getLast());
        }
        java.nio.file.Files.writeString(file, "<!DOCTYPE r [<!ENTITY a \"" + "x".repeat(1000) + "\"><!ENTITY b \""
                + "&a;".repeat(1000) + "\">]><r><i><t>" + "&b;".repeat(1000) + "</t></i></r>");
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class, () -> {
            try (XmlRecordReader r = XmlRecordReader.open(file)) {
                r.next();
                r.next();
            }
        });
    }

    /** L'XML che esporta il client si rilegge con le colonne di partenza, NULL e spazi compresi. */
    @Test
    void ilFileEsportatoDalClientTornaColonnePerNome(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("clienti.xml");
        List<deer.client.db.ColumnInfo> columns = List.of(
                new deer.client.db.ColumnInfo("id", "INTEGER", java.sql.Types.INTEGER),
                new deer.client.db.ColumnInfo("nome e cognome", "TEXT", java.sql.Types.VARCHAR),
                new deer.client.db.ColumnInfo("note", "TEXT", java.sql.Types.VARCHAR));
        try (RowWriter w = Exporters.open(ExportFormat.XML, file, ExportOptions.defaults())) {
            w.start(columns);
            w.row(Arrays.asList(1, "Rossi & figli", null));
            w.row(Arrays.asList(2, "  Bianchi ", ""));
            w.end();
        }
        assertEquals("riga", XmlRecordReader.candidates(file).getFirst().name());
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            assertEquals(List.of("id", "nome e cognome", "note"), r.next());
            assertEquals(Arrays.asList("1", "Rossi & figli", null), r.next());
            assertEquals(Arrays.asList("2", "  Bianchi ", ""), r.next());
            assertNull(r.next());
        }
        // Con le scelte proposte dalla finestra il testo vuoto non diventa NULL.
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            ConvertedRows rows = CsvImportPlan.propose(r.next(), List.of("note")).convert(r, List.of(ImportType.TEXT),
                    ImportOptions.proposedFor(r));
            assertEquals(Arrays.asList((Object) null), rows.next());
            assertEquals(List.of(""), rows.next());
        }
    }

    /** Due nomi che differiscono per un a capo o una tabulazione restano due colonne. */
    @Test
    void iNomiConACapoETabulazioniRestanoDistinti(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("nomi.xml");
        List<String> names = List.of("a b", "a\nb", "a\tb", "a\rb");
        try (RowWriter w = Exporters.open(ExportFormat.XML, file, ExportOptions.defaults())) {
            w.start(names.stream().map(n -> new deer.client.db.ColumnInfo(n, "TEXT", java.sql.Types.VARCHAR))
                    .toList());
            w.row(List.of("Londra", "Roma", "Pisa", "Lodi"));
            w.end();
        }
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            assertEquals(names, r.next());
            assertEquals(List.of("Londra", "Roma", "Pisa", "Lodi"), r.next());
        }
    }

    /** Un file scritto prima, dove i due nomi sono già lo stesso: nessun valore copre l'altro. */
    @Test
    void dueColonneConLoStessoNomeRestanoDue(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("vecchio.xml");
        Files.writeString(file, "<risultato><riga><colonna nome=\"a b\">Londra</colonna><colonna nome=\"a\nb\">Roma"
                + "</colonna></riga><riga><colonna nome=\"a b\" null=\"true\"/><colonna nome=\"a\nb\">Pisa</colonna>"
                + "</riga></risultato>");
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            assertEquals(List.of("a b", "a b (2)"), r.next());
            assertEquals(List.of("Londra", "Roma"), r.next());
            assertEquals(Arrays.asList(null, "Pisa"), r.next());
        }
    }

    /** Dove i NULL non si distinguono la proposta resta «vuoto come NULL». */
    @Test
    void unXmlDiAltriProponeAncoraIlVuotoComeNull(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("clienti.xml");
        Files.writeString(file, CLIENTI);
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            assertEquals(ImportOptions.defaults(), ImportOptions.proposedFor(r));
        }
    }

    /** Con una riga sola si ripete solo {@code colonna}: la riga resta la proposta. */
    @Test
    void ancheUnaRigaSolaEsportataSiRilegge(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("uno.xml");
        Files.writeString(file, "<risultato><riga><colonna nome=\"a\">1</colonna><colonna nome=\"b\">2</colonna>"
                + "</riga></risultato>");
        try (XmlRecordReader r = XmlRecordReader.open(file)) {
            assertEquals("riga", r.rowElement());
            assertEquals(List.of("a", "b"), r.next());
            assertEquals(List.of("1", "2"), r.next());
        }
    }

    /** Un file di altri con gli stessi nomi, ma un'altra radice, si legge come sempre. */
    @Test
    void unAltroFileConUnElementoColonnaNonCambia(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("altro.xml");
        Files.writeString(file, "<tabella><riga><colonna nome=\"a\">1</colonna></riga>"
                + "<riga><colonna nome=\"a\">2</colonna></riga></tabella>");
        try (XmlRecordReader r = XmlRecordReader.open(file, "riga")) {
            assertEquals(List.of("colonna_nome", "colonna"), r.next());
            assertEquals(List.of("a", "1"), r.next());
        }
    }
}
