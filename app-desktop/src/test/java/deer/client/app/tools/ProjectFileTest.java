package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.connections.ConnectionImport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il file di progetto condiviso. */
class ProjectFileTest {

    @Test
    void ilProgettoPortaConnessioniFiltriEScripts(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("sql"));
        Files.writeString(dir.resolve(ProjectFile.FILE), """
                {"format": 1, "name": "Negozio",
                 "connections": [{"id": "negozio-dev", "name": "Negozio", "driverId": "postgresql",
                   "host": "db.example.invalid", "port": 5432, "database": "negozio", "username": "app",
                   "customUrl": "jdbc:postgresql://db.example.invalid/negozio?socketFactory=x"}],
                 "filters": {"negozio-dev": {"includeSchemas": "public"}},
                 "scripts": "sql", "quality": "qualita"}
                """);
        ProjectFile p = ProjectFile.read(dir);
        assertEquals("Negozio", p.name());
        assertEquals("public", p.filters().get("negozio-dev").includeSchemas());
        assertEquals(dir.toAbsolutePath().resolve("sql").normalize(), p.scripts().orElseThrow());
        assertEquals(dir.toAbsolutePath().resolve("qualita").normalize(), p.quality().orElseThrow());
        Path tmp = p.connectionsFile(dir);
        var candidates = ConnectionImport.inspect(deer.client.core.JsonFileStore.newMapper()
                .readValue(tmp.toFile(), deer.client.connections.ConnectionStore.Document.class).connections(),
                id -> true);
        assertEquals(1, candidates.size());
        assertTrue(candidates.getFirst().risky(), "un URL scritto a mano passa dalla revisione dell'importazione");
        assertEquals("", candidates.getFirst().stripped().customUrl());
    }

    @Test
    void laCartellaDegliScriptNonEsceDalProgetto(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve(ProjectFile.FILE), "{\"scripts\": \"../altrove\"}");
        assertThrows(IOException.class, () -> ProjectFile.read(dir));
        Files.writeString(dir.resolve(ProjectFile.FILE), "{\"quality\": \"/etc\"}");
        assertThrows(IOException.class, () -> ProjectFile.read(dir));
        Files.writeString(dir.resolve(ProjectFile.FILE), "{}");
        assertTrue(ProjectFile.read(dir).quality().isEmpty());
    }

    @Test
    void unFormatoPiuRecenteNonSiLegge(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve(ProjectFile.FILE), "{\"format\": 99}");
        assertThrows(IOException.class, () -> ProjectFile.read(dir));
        assertThrows(IOException.class, () -> ProjectFile.read(dir.resolve("vuota")));
    }
}
