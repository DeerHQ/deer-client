package deer.client.app.notebook;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NotebookResultsTest {
    @TempDir
    Path dir;

    private static final List<ColumnInfo> COLUMNS = List.of(new ColumnInfo("nome", "TEXT", Types.VARCHAR,
            "clienti"), new ColumnInfo("email", "TEXT", Types.VARCHAR, "clienti"), new ColumnInfo("credito", "REAL",
            Types.DOUBLE, "clienti"));

    @AfterEach
    void pulisci() {
        Masking.init(dir.resolve("vuota"));
    }

    @Test
    void ilRisultatoSalvatoHaDataConteggioERigheEntroIlLimite() {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            rows.add(Arrays.asList("c" + i, "c" + i + "@example.org", i == 3 ? null : i * 1.5));
        }
        Notebook.Result r = NotebookResults.rows(COLUMNS, rows, true, new boolean[3],
                Instant.parse("2026-12-13T10:15:30.123Z")).limited(10);
        assertEquals("2026-12-13T10:15:30Z", r.ranAt());
        assertEquals(30, r.rowCount());
        assertTrue(r.moreRows());
        assertEquals(10, r.rows().size());
        assertTrue(r.truncated());
        assertNull(r.rows().get(3).get(2), "NULL resta NULL");
        assertEquals("3.0", r.rows().get(2).get(2));
        assertEquals(List.of("nome", "email", "credito"), r.columns().stream().map(Notebook.Column::name).toList());
        assertNull(r.masked());
    }

    @Test
    void leColonneSensibiliNonFinisconoInChiaroNelFile() throws Exception {
        ConnectionProfile p = ConnectionProfile.create("Negozio", "sqlite");
        Files.writeString(dir.resolve("masking.json"), "{\"format\":1,\"connections\":{\"" + p.id()
                + "\":[\"*email*\",\"altra.nome\"]}}", StandardCharsets.UTF_8);
        Masking.init(dir);
        boolean[] mask = NotebookResults.mask(p, COLUMNS);
        // «altra.nome» vale per il nome della colonna anche se la tabella è un'altra: la regola più prudente.
        assertArrayEquals(new boolean[] {true, true, false}, mask);
        List<List<Object>> rows = List.of(Arrays.asList("Ada", "ada@example.org", 12.0),
                Arrays.asList("Grace", null, 30.0));
        Notebook.Result r = NotebookResults.rows(COLUMNS, rows, false, mask, Instant.now());
        assertEquals(List.of("nome", "email"), r.masked());
        assertEquals(List.of(Masking.MASK, Masking.MASK, "12.0"), r.rows().get(0));
        assertNull(r.rows().get(1).get(1));
        Notebook nb = new Notebook(1, "", null, List.of(new Notebook.Cell("x", Notebook.Kind.SQL, "q1", null,
                "SELECT 1", null, r)));
        String json = NotebookFile.toJson(nb);
        assertFalse(json.contains("ada@example.org"));
        assertFalse(json.contains("Ada\""));
        assertTrue(json.contains("\"masked\""));
    }

    @Test
    void unValoreLunghissimoSiTronca() {
        String big = "x".repeat(NotebookResults.MAX_VALUE_LENGTH + 50);
        Notebook.Result r = NotebookResults.rows(List.of(new ColumnInfo("t", "TEXT", Types.CLOB)),
                List.of(List.of(big)), false, new boolean[1], Instant.now());
        assertEquals(NotebookResults.MAX_VALUE_LENGTH + 1, r.rows().getFirst().getFirst().length());
    }

    @Test
    void zeroRigheSalvateRiduceIlFileENonIlRisultatoASchermo() throws Exception {
        Notebook.Result r = NotebookResults.rows(COLUMNS,
                List.of(Arrays.asList("a", "b", 1), Arrays.asList("c", "d", 2)), false,
                new boolean[] {false, true, false}, Instant.now());
        assertEquals(2, r.rows().size());
        assertFalse(r.truncated(), "il grafico usa tutte le righe lette");
        assertEquals(Masking.MASK, r.rows().get(1).get(1));
        Notebook nb = new Notebook(1, "", new Notebook.Settings(0, false), List.of(new Notebook.Cell("x",
                Notebook.Kind.SQL, "q1", null, "SELECT 1", null, r)));
        Notebook.Result saved = NotebookFile.fromJson(NotebookFile.toJson(NotebookFile.normalize(nb)))
                .cells().getFirst().result();
        assertEquals(2, saved.rowCount());
        assertTrue(saved.rows().isEmpty());
        assertTrue(saved.truncated());
    }
}
