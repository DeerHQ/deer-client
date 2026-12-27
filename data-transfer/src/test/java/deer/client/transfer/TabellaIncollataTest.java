package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.driver.sqlite.SqlitePlugin;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** «Nuova tabella dagli appunti»: intestazione, tipi, CREATE TABLE e INSERT in anteprima. */
class TabellaIncollataTest {
    private static final List<List<String>> EXCEL = List.of(
            List.of("Codice", "Prezzo", "Dal", "Attivo", "Nome"),
            List.of("007", "9,90", "2024-01-01", "sì", "Rossi"),
            List.of("012", "12", "", "no", "O'Hara"));

    @Test
    void laPrimaRigaEUnIntestazioneSeSottoCiSonoDatiNonDiTesto() {
        assertTrue(PastedTable.looksLikeHeader(EXCEL));
        assertFalse(PastedTable.looksLikeHeader(List.of(List.of("1", "a"), List.of("2", "b"))));
        assertFalse(PastedTable.looksLikeHeader(List.of(List.of("a", "a"), List.of("x", "y"))));
        assertTrue(PastedTable.looksLikeHeader(List.of(List.of("nome", "città"), List.of("Rossi", "Bologna"))));
    }

    @Test
    void iTipiSiSuggerisconoEICodiciConZeriRestanoTesto() {
        PastedTable t = PastedTable.of(EXCEL, true);
        assertEquals(List.of("Codice", "Prezzo", "Dal", "Attivo", "Nome"), t.columns());
        assertEquals(List.of(ImportType.TEXT, ImportType.DECIMAL, ImportType.DATE, ImportType.BOOLEAN,
                ImportType.TEXT), t.types());
        var sqlite = new SqlitePlugin();
        assertEquals(List.of(Arrays.asList("007", new BigDecimal("9.90"), "2024-01-01", true, "Rossi"),
                Arrays.asList("012", new BigDecimal("12"), null, false, "O'Hara")), t.values(sqlite));
    }

    @Test
    void ilCreateTableEGliInsertSonoNelDialettoDiDestinazione() {
        PastedTable t = PastedTable.of(EXCEL, true);
        var sqlite = new SqlitePlugin();
        MetaNode table = new MetaNode(MetaKind.TABLE, "listino", null, null, null, null, "", false);
        String create = t.createTableSql(sqlite, table);
        assertTrue(create.startsWith("CREATE TABLE \"listino\""), create);
        assertTrue(create.contains("\"Prezzo\" DECIMAL(18,2)"), create);
        List<String> inserts = t.insertPreview(sqlite, table, 5);
        assertEquals(2, inserts.size());
        assertTrue(inserts.get(1).endsWith("('012', 12, NULL, 0, 'O''Hara')"), inserts.get(1));
        assertTrue(PastedTable.of(List.of(List.of("AB\r\nCD")), false).insertPreview(sqlite, table, 5).getFirst()
                .endsWith("('AB' || char(13) || '\nCD')"), "l'anteprima si copia, e un CR si perderebbe");
        PastedTable nul = PastedTable.of(List.of(List.of("AB\u0000CD")), false);
        assertThrows(IllegalArgumentException.class, () -> nul.insertPreview(sqlite, table, 5));
    }

    @Test
    void senzaIntestazioneLeColonneSiNumeranoELeRigheCorteSiAllungano() {
        PastedTable t = PastedTable.of(List.of(List.of("1", "x"), List.of("2")), false);
        assertEquals(List.of("colonna_1", "colonna_2"), t.columns());
        assertEquals(List.of(ImportType.INTEGER, ImportType.TEXT), t.types());
        assertEquals(Arrays.asList(2L, null), t.values(new SqlitePlugin()).get(1));
        assertEquals(LocalDate.of(2024, 1, 1), PastedTable.of(List.of(List.of("2024-01-01")), false).values(
                new deer.client.driver.duckdb.DuckDbPlugin()).getFirst().getFirst());
    }

    @Test
    void decimalScaleIsKept() {
        PastedTable t = PastedTable.of(List.of(List.of("0.123456789011"), List.of("0.000000000001")), false);
        MetaNode table = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
        String create = t.createTableSql(new SqlitePlugin(), table);
        assertTrue(create.contains("DECIMAL(18,12)"), create);
    }
}
