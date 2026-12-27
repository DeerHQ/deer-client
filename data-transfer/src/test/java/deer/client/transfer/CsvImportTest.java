package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CsvImportTest {

    @Test
    void unArrayJsonDiventaUnArrayTraGraffe() {
        assertEquals("{\"a\",\"b,c\",NULL,\"q\\\"t\\\\\",\"null\",\"\"}",
                ImportType.ARRAY.parse(" [\"a\", \"b,c\", null, \"q\\\"t\\\\\", \"null\", \"\"] "));
        assertEquals("{{1.50,-2},{true,3}}", ImportType.ARRAY.parse("[[1.50, -2], [true, 3]]"));
        assertEquals("{\"{\\\"a\\\":[1]}\"}", ImportType.ARRAY.parse("[{\"a\": [1]}]"));
        assertEquals("{}", ImportType.ARRAY.parse("[]"));
        for (String text : List.of("{a,b}", "[0:1]={7,8}", "[\"a\"", "[a]", "[1] [2]")) {
            assertEquals(text, ImportType.ARRAY.parse(text), "non è JSON: lo legge il server");
        }
    }

    @Test
    void ilMappingPerNomeIgnoraMaiuscoleAccentiESpazi() {
        CsvImportPlan plan = CsvImportPlan.propose(
                List.of("ID", "Data Nascita", "Città", "extra", "nome"),
                List.of("nome", "id", "data_nascita", "citta", "email"));

        assertEquals(4, plan.sourceOf(0));
        assertEquals(0, plan.sourceOf(1));
        assertEquals(1, plan.sourceOf(2));
        assertEquals(2, plan.sourceOf(3));
        assertEquals(-1, plan.sourceOf(4));
        assertEquals(List.of("nome", "id", "data_nascita", "citta"), plan.mappedTargets());
        assertEquals(List.of("extra"), plan.unusedSources());
    }

    /** Un foglio Excel con B1 vuota lascia il nome in C, anche nella scelta manuale. */
    @Test
    void unaCellaMancanteNellaTestataNonSpostaLeColonne() {
        var plan = CsvImportPlan.propose(Arrays.asList("id", null, "Nome"), List.of("id", "nome", "extra"));
        assertEquals(List.of("id", "", "Nome"), plan.header());
        assertEquals(0, plan.sourceOf(0));
        assertEquals(2, plan.sourceOf(1));
        assertEquals(-1, plan.sourceOf(2));
        assertEquals(List.of(""), plan.unusedSources());

        var manual = plan.withSource(2, 1);
        assertEquals(1, manual.sourceOf(2));
        assertEquals(2, manual.sourceOf(1));
        assertEquals(List.of(), manual.unusedSources());
    }

    @Test
    void ilNomeIdenticoVinceSuQuelloNormalizzato() {
        CsvImportPlan plan = CsvImportPlan.propose(List.of("Nome", "nome"), List.of("nome", "NOME"));

        assertEquals(1, plan.sourceOf(0));
        assertEquals(0, plan.sourceOf(1));
    }

    @Test
    void cambiareUnaSorgenteLaToglieAllaColonnaCheLaUsava() {
        CsvImportPlan plan = CsvImportPlan.propose(List.of("a", "b"), List.of("a", "b")).withSource(1, 0);

        assertEquals(-1, plan.sourceOf(0));
        assertEquals(0, plan.sourceOf(1));
        assertThrows(IndexOutOfBoundsException.class, () -> plan.withSource(0, 5));
    }

    @Test
    void ilTipoSuggeritoEIlPiuStrettoCheAccettaTuttiIValori() {
        assertEquals(ImportType.INTEGER, TypeGuess.guess(List.of("1", "-20", "", "300")));
        assertEquals(ImportType.DECIMAL, TypeGuess.guess(List.of("1", "2.5", "3,75", "1e3")));
        assertEquals(ImportType.TEXT, TypeGuess.guess(List.of("007", "12")), "gli zeri iniziali sono codici");
        assertEquals(ImportType.INTEGER, TypeGuess.guess(List.of("0", "1")), "0 e 1 sono interi");
        assertEquals(ImportType.BOOLEAN, TypeGuess.guess(List.of("true", "FALSE", "sì", "no")));
        assertEquals(ImportType.DATE, TypeGuess.guess(List.of("2024-02-29", "31/12/1999")));
        assertEquals(ImportType.TIMESTAMP, TypeGuess.guess(List.of("2024-02-29", "2024-03-01 10:15:30.5")));
        assertEquals(ImportType.TEXT, TypeGuess.guess(List.of("2024-02-30")), "una data impossibile è testo");
        assertEquals(ImportType.TEXT, TypeGuess.guess(List.of("1", "due")));
        assertEquals(ImportType.TEXT, TypeGuess.guess(Arrays.asList(null, "", "  ")));
    }

    @Test
    void ilCreateTableUsaIlQuotingEITipiDelChiamante() {
        List<String> columns = List.of("id", "nome \"vero\"");
        List<ImportType> types = TypeGuess.guessColumns(List.of(List.of("1", "a"), List.of("2")), 2);

        assertEquals(List.of(ImportType.INTEGER, ImportType.TEXT), types);
        assertEquals("CREATE TABLE \"t\" (\n  \"id\" BIGINT,\n  \"nome \"\"vero\"\"\" TEXT\n)",
                TypeGuess.createTable("t", columns, types, ExportOptions.DOUBLE_QUOTES));
        assertEquals("CREATE TABLE [t] (\n  [id] NUMBER(19),\n  [nome \"vero\"] CLOB\n)",
                TypeGuess.createTable("t", columns, types, n -> "[" + n + "]",
                        t -> t == ImportType.INTEGER ? "NUMBER(19)" : "CLOB"));
    }

    @Test
    void leRigheSiConvertonoSecondoMappingETipiEGliErroriHannoLaRiga() throws IOException {
        String csv = """
                codice;Importo;Attivo;Dal;Nota;Quando
                001;"1234,5";sì;2024-02-29;"due
                righe";2024-03-01T10:15:30Z
                002;abc;forse;2024-02-30;;
                003;;no;;  spazi  ;2024-03-01 10:15
                004;7;1;01/02/2024;x
                """;
        try (CsvReader reader = new CsvReader(new StringReader(csv), ';')) {
            CsvImportPlan plan = CsvImportPlan.propose(reader.next(),
                    List.of("codice", "importo", "attivo", "dal", "nota", "quando"));
            List<ImportType> types = List.of(ImportType.TEXT, ImportType.DECIMAL, ImportType.BOOLEAN, ImportType.DATE,
                    ImportType.TEXT, ImportType.TIMESTAMP);
            ConvertedRows rows = plan.convert(reader, types, ImportOptions.defaults());
            List<List<Object>> out = new ArrayList<>();
            rows.forEachRemaining(out::add);

            assertEquals(3, out.size());
            assertEquals(Arrays.asList("003", null, false, null, "  spazi  ",
                    LocalDateTime.of(2024, 3, 1, 10, 15)), out.get(1));
            assertEquals(Arrays.asList("004", new BigDecimal("7"), true, LocalDate.of(2024, 2, 1), "x", null),
                    out.get(2), "un campo che manca vale NULL");
            assertEquals(1, rows.rejectedRows());
            assertEquals(3, rows.errorCount());
            assertEquals(3, rows.convertedRows());
            ConversionError first = rows.errors().getFirst();
            assertEquals(4, first.line(), "la riga del file, contando l'a capo dentro il campo");
            assertEquals("importo", first.column());
            assertEquals("abc", first.value());
            assertEquals("attivo", rows.errors().get(1).column());
            assertEquals("dal", rows.errors().get(2).column());
        }
        try (CsvReader reader = new CsvReader(new StringReader(csv), ';')) {
            CsvImportPlan plan = CsvImportPlan.propose(reader.next(), List.of("importo", "quando"));
            ConvertedRows rows = plan.convert(reader, List.of(ImportType.TEXT, ImportType.TIMESTAMP),
                    new ImportOptions(false, true));
            List<Object> first = rows.next();
            assertEquals(List.of("1234,5", OffsetDateTime.of(2024, 3, 1, 10, 15, 30, 0, ZoneOffset.UTC)), first);
            assertEquals(Arrays.asList("abc", null), rows.next(), "senza emptyAsNull il testo vuoto resta, ma una data vuota è NULL");
        }
    }

    @Test
    void iNumeriDecimaliConLaVirgolaEGliInteriEnormiSiConvertono() {
        assertEquals(new BigDecimal("1.5"), ImportType.DECIMAL.parse(" 1,5 "));
        assertEquals(9_007_199_254_740_993L, ImportType.INTEGER.parse("9007199254740993"));
        assertEquals(new BigDecimal("123456789012345678901234567890"),
                ImportType.INTEGER.parse("123456789012345678901234567890"));
        assertThrows(IllegalArgumentException.class, () -> ImportType.DECIMAL.parse("1.234,5"));
        assertThrows(IllegalArgumentException.class, () -> ImportType.DATE.parse("2024-13-01"));
    }

    @Test
    void laNormalizzazioneTogliAccentiMaiuscoleESegni() {
        assertEquals("datanascita", CsvImportPlan.normalize("Data Nascità"));
        assertEquals("datanascita", CsvImportPlan.normalize("data_nascita"));
        assertFalse(CsvImportPlan.normalize("città").contains("à"));
    }
}
