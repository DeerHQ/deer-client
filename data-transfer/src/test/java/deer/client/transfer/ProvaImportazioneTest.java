package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProvaImportazioneTest {

    private static ImportComparison prova(ImportMode mode) {
        return new ImportComparison(List.of("id", "nome"), List.of(ImportType.INTEGER, ImportType.TEXT),
                List.of("id"), Set.of(), mode);
    }

    private static void riga(ImportComparison c, long line, Long id, String nome) {
        c.add(line, Arrays.asList(String.valueOf(id), nome), Arrays.asList(id, nome));
    }

    @Test
    void contaNuoveCambiateUgualiEScartate() {
        ImportComparison c = prova(ImportMode.UPSERT);
        riga(c, 2, 1L, "Anna");
        riga(c, 3, 2L, "Bruno");
        riga(c, 4, 3L, "Carla");
        riga(c, 5, 4L, "Dora");
        riga(c, 6, 4L, "Doppia");
        c.existing(Arrays.asList(1, "Anna"));
        c.existing(Arrays.asList(2, "Bruna"));
        ImportComparison.Result r = c.result();
        assertEquals(1, r.added());
        assertEquals(1, r.changed());
        assertEquals(1, r.unchanged());
        assertEquals(2, r.rejected().size());
        assertEquals(List.of("4"), r.repeatedKeys());
        assertEquals(1, r.updates().size());
        assertEquals(1, r.inserts().size());
    }

    @Test
    void saltaEAggiornaToccanoSoloLePreviste() {
        for (ImportMode mode : List.of(ImportMode.SKIP, ImportMode.UPDATE)) {
            ImportComparison c = prova(mode);
            riga(c, 2, 1L, "nuovo nome");
            riga(c, 3, 2L, "Bruno");
            c.existing(Arrays.asList(1, "Anna"));
            ImportComparison.Result r = c.result();
            assertEquals(mode == ImportMode.SKIP ? 1 : 0, r.inserts().size());
            assertEquals(mode == ImportMode.UPDATE ? 1 : 0, r.updates().size());
        }
    }

    @Test
    void scartiRiletticiELarghezzaFissa(@TempDir Path dir) throws Exception {
        Path rejected = dir.resolve("scarti.csv");
        RejectedRows.write(rejected, List.of("id", "nome"), "import_error",
                List.of(new ImportComparison.Rejected(2, Arrays.asList("x", "a \"b\", c"), null)), r -> "motivo");
        try (CsvReader reader = CsvReader.open(rejected, java.nio.charset.StandardCharsets.UTF_8, ',')) {
            assertEquals(List.of("id", "nome", "import_error"), reader.next());
            assertEquals(List.of("x", "a \"b\", c", "motivo"), reader.next());
        }
        Path fixed = Files.writeString(dir.resolve("fisso.txt"), "id nome\n1  Anna\n");
        try (FixedWidthReader reader = FixedWidthReader.open(fixed, java.nio.charset.StandardCharsets.UTF_8,
                List.of(3))) {
            assertEquals(List.of("id", "nome"), reader.next());
            assertEquals(List.of("1", "Anna"), reader.next());
        }
    }
}
