package deer.client.app.nosql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.nosql.JsonDocumentFiles.Format;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'export dei documenti non tocca i file che non sono stati scelti. */
class DocumentExportTest {
    @TempDir
    Path dir;

    private static final DocumentExport.Source ONE = json -> {
        json.accept("{\"a\":1}");
        return 1;
    };

    @Test
    void unPartGiaPresenteRestaIntatto() throws Exception {
        for (String name : List.of("dati.json", "esistente.jsonl", "controllo.ndjson")) {
            Path other = Files.writeString(dir.resolve(name + ".part"), "da recuperare");
            Path file = dir.resolve(name);

            assertEquals(1, DocumentExport.write(file, name.endsWith(".json") ? Format.ARRAY : Format.LINES, ONE));

            assertEquals("da recuperare", Files.readString(other));
            assertEquals(true, Files.readString(file).contains("\"a\""));
        }
        assertEquals(6, names().size());
    }

    @Test
    void seFallisceNonRestaNienteEIlFileSceltoNonCambia() throws Exception {
        Path file = Files.writeString(dir.resolve("dati.json"), "quello di prima");
        Files.writeString(dir.resolve("dati.json.part"), "da recuperare");

        assertThrows(IOException.class, () -> DocumentExport.write(file, Format.ARRAY, json -> {
            json.accept("{\"a\":1}");
            throw new IOException("il server si è fermato");
        }));

        assertEquals("quello di prima", Files.readString(file));
        assertEquals("da recuperare", Files.readString(dir.resolve("dati.json.part")));
        assertEquals(List.of("dati.json", "dati.json.part"), names());
    }

    private List<String> names() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }
}
