package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code shell.json} su un disco fermo: chi cambia o ascolta le preferenze non lo aspetta. */
class ShellSettingsFermeTest {
    @TempDir
    Path dir;
    private final WriteBehind writes = new WriteBehind();

    @Test
    void conIlFileFermoLeModificheValgonoSubitoENessunoAspetta() throws Exception {
        Path file = dir.resolve(ShellSettings.FILE_NAME);
        ShellSettings settings = new ShellSettings(file, writes);
        List<String> heard = new ArrayList<>();
        try (FileFermo fermo = new FileFermo(writes, file)) {
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                settings.update(p -> p.withWorkspace("uno"));
                settings.addListener(p -> heard.add(p.workspace()));
                settings.update(p -> p.withWorkspace("due"));
                settings.update(p -> p.withShowHome(false));
            });
            assertEquals("due", settings.get().workspace());
            assertEquals(List.of("due", "due"), heard);
            assertFalse(Files.exists(file));
            fermo.sblocca();
            assertTrue(writes.drain(Duration.ofSeconds(30)));
        }
        ShellPrefs saved = new JsonFileStore<>(file, ShellPrefs.class).read().orElseThrow();
        assertEquals(settings.get(), saved.normalized(), "sul file c'è lo stato più recente");
        assertEquals("due", new ShellSettings(file, writes).get().workspace());
    }

    @Test
    void lePreferenzeLetteInAnticipoSonoQuelleCheSiAprono() throws Exception {
        Files.writeString(dir.resolve(ShellSettings.FILE_NAME), "{\"workspace\":\"letto prima\"}");
        ShellSettings early = ShellSettings.preload(dir, writes);
        Files.writeString(dir.resolve(ShellSettings.FILE_NAME), "{\"workspace\":\"dopo\"}");
        assertEquals("letto prima", ShellSettings.open(dir, writes).get().workspace(), "il file si legge una volta");
        assertTrue(early == ShellSettings.current() && early == ShellSettings.preload(dir, writes));
    }
}
