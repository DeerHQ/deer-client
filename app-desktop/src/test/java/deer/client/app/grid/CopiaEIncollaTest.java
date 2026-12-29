package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CopiaEIncollaTest {
    private static final List<String> HEAD = List.of("id", "nota");
    private static final List<List<Object>> ROWS = List.of(Arrays.asList(1, "a;b"), Arrays.asList(2, null),
            Arrays.asList(3, "di \"lui\"\nriga"));

    @Test
    void separatoreIntestazioneVirgoletteENull() {
        CopyOptions o = new CopyOptions(";", true, CopyOptions.Quoting.WHEN_NEEDED, '"', "NULL", "\n", true, true);
        assertEquals("id;nota\n1;\"a;b\"\n2;NULL\n3;\"di \"\"lui\"\"\nriga\"\n", o.format(HEAD, ROWS));
    }

    @Test
    void ilSeparatoreNelTestoPerNullNonSpostaLaColonnaSuccessiva() {
        var options = new CopyOptions(",", true, CopyOptions.Quoting.WHEN_NEEDED, '"',
                "assente, ignoto", "\n", true, true);
        String text = options.format(List.of("id", "nota", "saldo"), List.of(Arrays.asList(1, null, 25)));
        assertEquals(List.of(List.of("id", "nota", "saldo"), List.of("1", "assente, ignoto", "25")),
                PasteParser.parse(text));
    }

    @Test
    void senzaVirgoletteSeparatoriEACapoDiventanoSpazi() {
        CopyOptions o = new CopyOptions("\t", false, CopyOptions.Quoting.NEVER, '"', "", "\r\n", true, true);
        assertEquals("1\ta;b\r\n2\t\r\n3\tdi \"lui\" riga\r\n", o.format(HEAD, ROWS));
    }

    @Test
    void sempreTraVirgoletteTranneINull() {
        CopyOptions o = new CopyOptions(",", false, CopyOptions.Quoting.ALWAYS, '\'', "", "\n", true, true);
        assertEquals("'1','a;b'\n'2',\n", o.format(HEAD, ROWS.subList(0, 2)));
    }

    @Test
    void incollaTestoSeparatoDaTabulazioni() {
        assertEquals(List.of(List.of("1", "a"), List.of("2", "")), PasteParser.parse("1\ta\n2\t\n"));
        assertEquals('\t', PasteParser.detectDelimiter("a\tb"));
    }

    @Test
    void incollaCsvConVirgoletteEACapo() {
        assertEquals(List.of(List.of("1", "a,b"), List.of("2", "x\"y\nz")),
                PasteParser.parse("1,\"a,b\"\r\n2,\"x\"\"y\nz\"\r\n"));
        assertEquals(List.of(List.of("1", "2", "3")), PasteParser.parse("1;2;3"));
        assertEquals(List.of(), PasteParser.parse(""));
    }

    @Test
    void separatorsInsideQuotesDoNotCount() {
        assertEquals(List.of(List.of("id", "nota", "tot"), List.of("1", "A\tB", "12.3")),
                PasteParser.parse("id,nota,tot\n1,\"A\tB\",12.3"));
        assertEquals(';', PasteParser.detectDelimiter("id;\"reparto,nome,paese,anno\";prezzo\n1;produzione;100"));
    }

    @Test
    void ilBomInizialeNonRompeLaPrimaIntestazioneTraVirgolette() {
        assertEquals(List.of(List.of("nome,cognome", "id", "tot"), List.of("Rossi, Mario", "61", "2026")),
                PasteParser.parse("\uFEFF\"nome,cognome\",id,tot\r\n\"Rossi, Mario\",61,2026\r\n"));
        assertEquals(';', PasteParser.detectDelimiter("\uFEFF\"a,b,c\";d\n1;2"));
        assertEquals(List.of(), PasteParser.parse("\uFEFF"));
        assertEquals(List.of(List.of("a", "\uFEFFb")), PasteParser.parse("a,\uFEFFb"));
    }

    @Test
    void riconosceLIntestazione() {
        assertTrue(PasteParser.isHeader(List.of("ID", "nota"), HEAD));
        assertFalse(PasteParser.isHeader(List.of("1", "nota"), HEAD));
    }
}
