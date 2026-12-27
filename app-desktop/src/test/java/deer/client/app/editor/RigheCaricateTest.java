package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.transfer.ExportTask;
import deer.client.db.ColumnInfo;
import deer.client.engine.ValueFormatter;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'export delle righe caricate scrive ciò che la griglia mostrava al clic, anche se poi cambia. */
class RigheCaricateTest {
    private static final ColumnInfo ID = new ColumnInfo("id", "INTEGER", Types.INTEGER);
    private static final ColumnInfo NAME = new ColumnInfo("nome", "TEXT", Types.VARCHAR);

    private final List<ColumnInfo> columns = new ArrayList<>(List.of(ID, NAME));
    private final List<Object> first = Arrays.asList(1, "Ada");
    private final List<Object> second = Arrays.asList(1, "Ada");
    private final List<List<Object>> shown = new ArrayList<>(List.of(first, second));
    private final Map<List<Object>, Map<Integer, Object>> edits = new IdentityHashMap<>();

    private static List<List<Object>> all(LoadedRows rows) {
        List<List<Object>> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            out.add(rows.row(i));
        }
        return out;
    }

    @Test
    void ciòCheCambiaDopoIlClicNonEntra() {
        edits.put(second, new HashMap<>(Map.of(1, "Bea")));
        LoadedRows rows = new LoadedRows(columns, shown, edits, false);
        shown.add(Arrays.asList(3, "Carla"));
        edits.get(second).put(1, "cambiato");
        edits.put(first, new HashMap<>(Map.of(1, "cambiato")));
        columns.set(1, new ColumnInfo("nome", "VARCHAR(20)", Types.VARCHAR));
        assertEquals(List.of(List.of(1, "Ada"), List.of(1, "Bea")), all(rows));
        assertEquals(List.of(ID, NAME), rows.columns());
    }

    @Test
    void unaModificaANullEUnaRigaCortaDannoNull() {
        Map<Integer, Object> cleared = new HashMap<>();
        cleared.put(1, null);
        edits.put(first, cleared);
        shown.set(1, List.of(2));
        assertEquals(List.of(Arrays.asList(1, null), Arrays.asList(2, null)),
                all(new LoadedRows(columns, shown, edits, false)));
    }

    @Test
    void unBinarioCaricatoInteroSiScriveUnAnteprimaFermaTutto(@TempDir Path dir) throws Exception {
        ColumnInfo data = new ColumnInfo("dati", "bytea", Types.BINARY);
        byte[] small = new byte[163];
        small[162] = 7;
        List<Object> preview = Arrays.asList(2, new ValueFormatter.Binary(new byte[64], 65));
        List<List<Object>> rows = new ArrayList<>(List.of(
                Arrays.asList(1, new ValueFormatter.Binary(small, small.length)), preview));
        Path file = Files.writeString(dir.resolve("a.sql"), "buono");
        IOException e = assertThrows(IOException.class, () -> ExportTask.write(
                new LoadedRows(List.of(ID, data), rows, edits, false), file,
                part -> Exporters.open(ExportFormat.SQL_INSERT, part, ExportOptions.defaults()), () -> false));
        assertTrue(e.getMessage().contains("dati"), e.getMessage());
        assertEquals("buono", Files.readString(file));

        // Cambiato a mano il valore c'è tutto: si scrivono i byte, non il loro testo.
        edits.put(preview, new HashMap<>(Map.of(1, "0xdead")));
        ExportTask.write(new LoadedRows(List.of(ID, data), rows, edits, false), file,
                part -> Exporters.open(ExportFormat.SQL_INSERT, part, ExportOptions.defaults().withBom(false)),
                () -> false);
        assertEquals("INSERT INTO \"risultato\" (\"id\", \"dati\") VALUES (1, X'" + "00".repeat(162) + "07');\n"
                + "INSERT INTO \"risultato\" (\"id\", \"dati\") VALUES (2, X'DEAD');\n", Files.readString(file));

        edits.clear();
        List<List<Object>> unread = List.of(Arrays.asList(1, new ValueFormatter.Lob(true, 5000)));
        assertThrows(IOException.class, () -> ExportTask.write(new LoadedRows(List.of(ID, data), unread, edits,
                false), file, part -> Exporters.open(ExportFormat.CSV, part, ExportOptions.defaults()), () -> false));
    }

    @Test
    void unTestoDiCuiCELAnteprimaFermaTutto(@TempDir Path dir) throws Exception {
        String cut = "x".repeat(ValueFormatter.LOB_PREVIEW) + "…";
        List<Object> preview = Arrays.asList(1, cut);
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        IOException e = assertThrows(IOException.class, () -> csv(List.of(preview), false, file));
        assertTrue(e.getMessage().contains("nome"), e.getMessage());
        assertEquals("buono", Files.readString(file));

        // Un testo lungo quanto l'anteprima, o che finisce con i puntini, è intero.
        csv(List.of(Arrays.asList(1, cut.substring(1)), Arrays.asList(2, "e così via…")), false, file);
        assertTrue(Files.readString(file).endsWith("e così via…\r\n"));
        // Cambiato a mano il valore c'è tutto.
        edits.put(preview, new HashMap<>(Map.of(1, "nuovo")));
        csv(List.of(preview), false, file);
        assertTrue(Files.readString(file).endsWith("nuovo\r\n"));
    }

    /** Un risultato di una sessione precedente ha valori più corti, e dei binari solo la dimensione. */
    @Test
    void unRisultatoSalvatoNonSiEsportaTagliato(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("a.csv");
        for (Object v : List.of("x".repeat(5000), new byte[3], new ValueFormatter.Binary(new byte[100], 100),
                new ValueFormatter.Lob(false, 5000))) {
            var saved = deer.client.app.shell.ResultSnapshots.prepare(columns, List.of(Arrays.asList(1, v)),
                    java.time.Instant.EPOCH);
            assertThrows(IOException.class, () -> csv(saved.rows(), true, file), () -> v.getClass().toString());
        }
        csv(List.of(Arrays.asList(1, "[a byte]")), true, file);
        assertTrue(Files.exists(file));
    }

    private void csv(List<List<Object>> rows, boolean saved, Path file) throws IOException {
        ExportTask.write(new LoadedRows(columns, rows, edits, false, saved), file,
                part -> Exporters.open(ExportFormat.CSV, part, ExportOptions.defaults()), () -> false);
    }

    @Test
    void unRisultatoSimulatoLoDiceInOgniRiga() {
        LoadedRows rows = new LoadedRows(columns, shown, edits, true);
        assertEquals(List.of("simulato", "id", "nome"), rows.columns().stream().map(ColumnInfo::label).toList());
        assertEquals(List.of(true, 1, "Ada"), rows.row(0));
    }

    @Test
    void unExportAnnullatoLasciaIlFileDiPrima(@TempDir Path dir) throws Exception {
        LoadedRows rows = new LoadedRows(columns, shown, edits, false);
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        AtomicInteger asked = new AtomicInteger();
        assertThrows(CancellationException.class, () -> ExportTask.write(rows, file,
                part -> Exporters.open(ExportFormat.CSV, part, ExportOptions.defaults()),
                () -> asked.incrementAndGet() > 1));
        assertEquals("buono", Files.readString(file));
        assertFalse(Files.exists(dir.resolve("a.csv.part")));

        assertEquals(2, ExportTask.write(rows, file,
                part -> Exporters.open(ExportFormat.CSV, part, ExportOptions.defaults().withBom(false)),
                () -> false));
        assertEquals(3, Files.readAllLines(file).size());
    }
}
