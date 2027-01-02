package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class StartArgumentsTest {
    @Test
    void fileConnessioneEDatabaseMaNessunaPassword() {
        var a = StartArguments.parse(List.of("--connection", "prova", "--password", "x", "è qui.sql",
                "--database", "db"), Path.of("cartella"));
        assertEquals("prova", a.connection());
        assertEquals("db", a.database());
        assertEquals(List.of(Path.of("cartella", "è qui.sql").toAbsolutePath()), a.files());
        assertEquals(List.of("--password"), a.unknown());
    }
}
