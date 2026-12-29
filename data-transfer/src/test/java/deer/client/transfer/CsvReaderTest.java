package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CsvReaderTest {

    private static List<List<String>> readAll(CsvReader r) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        for (List<String> row = r.next(); row != null; row = r.next()) {
            rows.add(row);
        }
        return rows;
    }

    private static List<List<String>> read(String csv, char delimiter) throws IOException {
        try (CsvReader r = new CsvReader(new StringReader(csv), delimiter)) {
            return readAll(r);
        }
    }

    @Test
    void leggeCampiTraVirgoletteConVirgoleVirgoletteEACapo() throws Exception {
        String csv = "a,b,c\r\n1,\"Rossi, \"\"Mario\"\"\r\nsecondo\",x\r\n\"\",,\"ultimo\"";

        assertEquals(List.of(
                List.of("a", "b", "c"),
                List.of("1", "Rossi, \"Mario\"\r\nsecondo", "x"),
                List.of("", "", "ultimo")), read(csv, ','));
    }

    @Test
    void accettaLfCrERigheVuoteEIgnoraIlBom() throws Exception {
        assertEquals(List.of(List.of("a", "b"), List.of("1", "2"), List.of("3", "")),
                read("﻿a;b\n\n1;2\r3;\n\n", ';'));
    }

    @Test
    void unaVirgolettaInMezzoAUnCampoEUnCarattereQualunque() throws Exception {
        assertEquals(List.of(List.of("pollici 5\"", "okx")), read("pollici 5\",\"ok\"x", ','));
    }

    @Test
    void ilNumeroDiRigaContaGliACapoDentroICampi() throws Exception {
        try (CsvReader r = new CsvReader(new StringReader("h\n\"a\nb\nc\"\nd\n"), ',')) {
            r.next();
            assertEquals(1, r.lineNumber());
            r.next();
            assertEquals(2, r.lineNumber());
            r.next();
            assertEquals(5, r.lineNumber());
            assertNull(r.next());
            assertEquals(3, r.recordCount());
        }
    }

    @Test
    void virgoletteNonChiuseSonoUnErroreConLaRiga() {
        IOException e = assertThrows(IOException.class, () -> read("a\nb\n\"aperto,\n", ','));
        assertEquals("virgolette non chiuse nel record che comincia alla riga 3", e.getMessage());
    }

    @Test
    void rilevaIlDelimitatore() {
        assertEquals(';', CsvReader.detectDelimiter("nome;città;note\nRossi;Milano;\"a, b, c\"\nBianchi;Roma;x\n", true));
        assertEquals('\t', CsvReader.detectDelimiter("a\tb\n1,5\t2,5\n", true));
        assertEquals('|', CsvReader.detectDelimiter("a|b|c\n1|2|3", true));
        assertEquals(',', CsvReader.detectDelimiter("a,b\n1,2\n", true));
        assertEquals(',', CsvReader.detectDelimiter("una sola colonna\nvalore\n", true));
    }

    @Test
    void apreUnFileConBomRilevandoDelimitatoreECodifica(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("dati.csv");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        bytes.write("città;prezzo\r\nForlì;\"1,5\"\r\n".getBytes(StandardCharsets.UTF_8));
        Files.write(file, bytes.toByteArray());

        try (CsvReader r = CsvReader.open(file, StandardCharsets.ISO_8859_1, null)) {
            assertEquals(';', r.delimiter());
            assertEquals(List.of(List.of("città", "prezzo"), List.of("Forlì", "1,5")), readAll(r));
        }
    }

    @Test
    void usaLaCodificaDataSenzaBomEUtf16ConBom() throws Exception {
        byte[] latin1 = "è,à\n".getBytes(StandardCharsets.ISO_8859_1);
        try (CsvReader r = CsvReader.open(new ByteArrayInputStream(latin1), StandardCharsets.ISO_8859_1, ',')) {
            assertEquals(List.of("è", "à"), r.next());
        }
        byte[] utf16 = "﻿è\tà\n".getBytes(StandardCharsets.UTF_16LE);
        try (CsvReader r = CsvReader.open(new ByteArrayInputStream(utf16), StandardCharsets.UTF_8, null)) {
            assertEquals('\t', r.delimiter());
            assertEquals(List.of("è", "à"), r.next());
        }
    }

    /** Il primo carattere non ASCII è oltre il campione: prima diventava «\ufffd» senza un avviso. */
    @Test
    void unFileWindows1252NonSiLeggeComeUtf8MaNellaSuaCodifica(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("prezzi.csv");
        String text = "id;testo\r\n" + "1;Roma\r\n".repeat(20_000) + "21;Caffè €\r\n";
        Files.write(file, text.getBytes("windows-1252"));

        List<CsvEncoding> choices = CsvEncoding.choices(file);
        assertEquals("windows-1252", choices.getFirst().charset().name());
        assertEquals("21;Caffè €", choices.getFirst().sample());
        try (CsvReader r = CsvReader.open(file, choices.getFirst().charset(), null)) {
            assertEquals(List.of("21", "Caffè €"), readAll(r).getLast());
        }
        try (CsvReader r = CsvReader.open(file, StandardCharsets.UTF_8, null)) {
            assertTrue(assertThrows(IOException.class, () -> readAll(r)).getMessage().contains("UTF-8"));
        }
    }

    /** Un byte che la codifica scelta non ha la esclude: in windows-1252 0x81 non è un carattere. */
    @Test
    void siPropongonoSoloLeCodificheCheLeggonoTuttoIlFile(@TempDir Path dir) throws Exception {
        Path dos = Files.write(dir.resolve("dos.csv"), "a;b\n1;Müller\n".getBytes("IBM850"));
        List<String> names = CsvEncoding.choices(dos).stream().map(e -> e.charset().name()).toList();
        assertTrue(names.contains("IBM850") && !names.contains("windows-1252"), names.toString());

        assertEquals(List.of(), CsvEncoding.choices(Files.writeString(dir.resolve("utf8.csv"), "a\nCaffè €\n")));
        assertEquals(List.of(), CsvEncoding.choices(Files.write(dir.resolve("utf16.csv"),
                "\ufeffa\nCaffè\n".getBytes(StandardCharsets.UTF_16LE))));
    }

    @Test
    void unFileGrandeSiLeggeDopoIlCampioneDiRilevamento(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("grande.csv");
        StringBuilder b = new StringBuilder("n;testo\n");
        for (int i = 0; i < 20_000; i++) {
            b.append(i).append(";\"riga\n").append(i).append("\"\n");
        }
        Files.writeString(file, b);

        try (CsvReader r = CsvReader.open(file, StandardCharsets.UTF_8, null)) {
            List<List<String>> rows = readAll(r);
            assertEquals(20_001, rows.size());
            assertEquals(List.of("19999", "riga\n19999"), rows.getLast());
        }
    }

    @Test
    void ilCsvEsportatoSiRileggeUguale() throws Exception {
        byte[] bytes = Samples.exportBytes(ExportFormat.CSV, ExportOptions.defaults());
        try (CsvReader r = CsvReader.open(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8, null)) {
            r.next();
            List<String> first = r.next();
            assertEquals("Rossi, \"Mario\"\nsecondo", first.get(1));
            assertEquals("àè ✓ 😀 | <b>&</b> l'apice", first.get(7));
        }
    }
}
