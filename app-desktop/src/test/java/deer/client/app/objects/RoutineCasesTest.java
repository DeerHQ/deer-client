package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import deer.client.db.Routines;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RoutineCasesTest {

    @Test
    void iValoriRiservatiNonSiScrivono(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("casi.json");
        new RoutineCases(file).save("r", "uno",
                List.of(new Routines.Argument(Routines.Choice.VALUE, "segretissimo", true)));
        assertFalse(Files.readString(file).contains("segretissimo"));
        assertEquals("", new RoutineCases(file).read("r").get("uno").getFirst().text());
    }
}
