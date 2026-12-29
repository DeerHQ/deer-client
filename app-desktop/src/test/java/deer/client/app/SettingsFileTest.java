package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.save.JsonFileUpdates;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Scrivere le preferenze non toglie dal file ciò che questa versione non conosce. */
class SettingsFileTest {
    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();

    @TempDir
    Path dir;

    @Test
    void iCampiDiUnaVersionePiuRecenteRestano() throws IOException {
        Path path = dir.resolve("settings.json");
        Files.writeString(path, """
                {"futureSchemaVersion":99,"theme":"dark","language":"it",
                 "futurePreference":{"layout":"inventato","columns":[3,7]},
                 "editor":{"fontSize":18,"futureEditorOption":"caffè"}}
                """);
        JsonNode before = MAPPER.readTree(path.toFile());
        SettingsFile file = new SettingsFile(path);
        Settings read = file.read();
        assertEquals("dark", read.theme());
        file.write(read.withWindow(1000, 700, false, 0.25));

        JsonNode after = MAPPER.readTree(path.toFile());
        assertEquals(before.get("futureSchemaVersion"), after.get("futureSchemaVersion"));
        assertEquals(before.get("futurePreference"), after.get("futurePreference"));
        assertEquals("caffè", after.path("editor").path("futureEditorOption").asText());
        Settings again = new SettingsFile(path).read();
        assertEquals(read.withWindow(1000, 700, false, 0.25).normalized(), again);
    }

    @Test
    void unaVoceToltaQuiSiToglieAncheDalFile() throws IOException {
        JsonNode merged = JsonFileUpdates.merge(tree("{'a':{'x':1,'y':2},'b':1}"), tree("{'a':{'y':2},'b':1}"),
                tree("{'a':{'x':1,'y':2,'z':3},'b':1}"));
        assertEquals(tree("{'a':{'y':2,'z':3},'b':1}"), merged);
    }

    @Test
    void unFileCheNonSiLeggeSiRiscriveIntero() throws IOException {
        for (String broken : new String[] {"null", "[]", "{\"theme\":"}) {
            Path path = dir.resolve("settings.json");
            Files.writeString(path, broken);
            new SettingsFile(path).write(Settings.defaults());
            assertEquals(Settings.defaults().normalized(), new SettingsFile(path).read(), broken);
        }
    }

    @Test
    void conservaIlContenutoAccodatoPrimaDiRiscrivereLePreferenze() throws IOException {
        Path path = dir.resolve("settings.json");
        String twoDocuments = """
                {"theme":"dark","language":"it"}
                {"language":"fr","pageSize":727}
                """;
        Files.writeString(path, twoDocuments);
        SettingsFile file = new SettingsFile(path);
        SettingsFile.Loaded loaded = file.load();
        assertEquals(Settings.defaults(), loaded.value());
        assertEquals(twoDocuments, Files.readString(loaded.backup()));

        String trailingBytes = "{\"theme\":\"dark\"}!broken";
        Files.writeString(path, trailingBytes);
        Settings changed = loaded.value().withLanguage("it");
        file.write(changed);
        assertEquals(changed.normalized(), new SettingsFile(path).read());
        assertEquals(twoDocuments, Files.readString(loaded.backup()));
        try (var files = Files.list(dir)) {
            var laterCopies = files.filter(copy -> copy.getFileName().toString().endsWith(".recovery.json"))
                    .filter(copy -> !copy.equals(loaded.backup())).toList();
            assertEquals(1, laterCopies.size());
            assertEquals(trailingBytes, Files.readString(laterCopies.getFirst()));
        }
    }

    private static JsonNode tree(String json) throws IOException {
        return MAPPER.readTree(json.replace('\'', '"'));
    }
}
