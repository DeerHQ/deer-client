package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextVersionsTest {
    @TempDir
    Path dir;

    private static TextVersions.Version version(String editor, String text) {
        return new TextVersions.Version(editor, "SQL", "c1", "", Instant.now(), text);
    }

    @Test
    void mascheraCercaECancella() throws IOException {
        Path file = dir.resolve("versions.json");
        TextVersions versions = new TextVersions(file, Runnable::run, () -> true);
        versions.add(version("a", "ALTER ROLE x PASSWORD 'segretissima'")).join();
        versions.add(version("a", "ALTER ROLE x PASSWORD 'segretissima'")).join();
        versions.add(version("b", "SELECT 1")).join();
        assertFalse(Files.readString(file).contains("segretissima"));
        assertEquals(1, versions.find("a", "").join().size());
        assertEquals("SELECT 1", versions.find(null, "select").join().getFirst().text());
        versions.clear().join();
        assertFalse(Files.readString(file).contains("SELECT 1"));
    }

    @Test
    void oltreLoSpazioEsconoLePiuVecchie() {
        TextVersions versions = new TextVersions(dir.resolve("v.json"), Runnable::run, () -> true);
        versions.limits(30, 1).join();
        versions.add(version("a", "a".repeat(600_000))).join();
        versions.add(version("a", "b".repeat(600_000))).join();
        assertEquals(1, versions.find(null, "").join().size());
        assertEquals('b', versions.find(null, "").join().getFirst().text().charAt(0));
    }

    @Test
    void unaConnessioneEsclusaNonSiSalva() {
        TextVersions versions = new TextVersions(dir.resolve("v.json"), Runnable::run, () -> true);
        versions.add(version("a", "SELECT 1")).join();
        versions.excludeConnection("c1", true).join();
        versions.add(version("a", "SELECT 2")).join();
        assertEquals(0, versions.find(null, "").join().size());
    }
}
