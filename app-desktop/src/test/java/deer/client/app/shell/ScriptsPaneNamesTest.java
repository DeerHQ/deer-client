package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScriptsPaneNamesTest {
    @TempDir
    Path dir;

    @Test
    void unNomeLiberoSiTrovaContando() throws IOException {
        assertEquals("script.sql", ScriptsPane.uniqueName(dir, "script", ".sql"));
        Files.createFile(dir.resolve("script.sql"));
        Files.createFile(dir.resolve("script-2.sql"));
        assertEquals("script-3.sql", ScriptsPane.uniqueName(dir, "script", ".sql"));
    }

    @Test
    void lEstensioneSqlSiAggiungeSoloSeManca() {
        assertEquals("ordini.sql", ScriptsPane.withSql("ordini"));
        assertEquals("ordini.SQL", ScriptsPane.withSql("ordini.SQL"));
    }

    @Test
    void iNomiConSeparatoriNonSonoAccettati() {
        assertTrue(ScriptsPane.validName("report mensile.sql"));
        assertFalse(ScriptsPane.validName("../fuori.sql"));
        assertFalse(ScriptsPane.validName("a/b.sql"));
        assertFalse(ScriptsPane.validName(" "));
        assertFalse(ScriptsPane.validName(".nascosto"));
    }
}
