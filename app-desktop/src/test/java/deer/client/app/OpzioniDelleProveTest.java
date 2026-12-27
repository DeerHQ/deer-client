package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le prove con la finestra vera girano con le stesse opzioni della memoria dell'app. */
class OpzioniDelleProveTest {

    @Test
    void iFigliDiButtonsSmokeEreditanoLeOpzioniXx() {
        List<String> command = ButtonsSmoke.childCommand(
                List.of("-Dfile.encoding=UTF-8", "-XX:+UseCompactObjectHeaders"), "it", "IT", Path.of("casa"), 3);

        int option = command.indexOf("-XX:+UseCompactObjectHeaders");
        assertTrue(option > 0 && option < command.indexOf("-cp"), command.toString());
        assertEquals("3", command.getLast());
    }

    @Test
    void iFigliDiButtonsSmokeEreditanoLaRegolaSuiFile() {
        List<String> parent = List.of("-javaagent:regola.jar", "-Ddeerclient.filerule=on");
        List<String> command = ButtonsSmoke.childCommand(parent, "it", "IT", Path.of("casa"), 3);

        assertTrue(command.subList(0, command.indexOf("-cp")).containsAll(parent), command.toString());
    }

    @Test
    void ogniProvaDiGradleAggiungeLeOpzioniDellaMemoria() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("build.gradle.kts"));
        int launches = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).strip().startsWith("jvmArgs(\"--enable-native-access")) {
                launches++;
                assertEquals("jvmArgs(memoryOptions)", lines.get(i + 1).strip(), "riga " + (i + 1));
            }
        }
        assertFalse(launches == 0, "Nessun jvmArgs trovato in build.gradle.kts");
    }
}
