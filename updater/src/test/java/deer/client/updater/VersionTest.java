package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class VersionTest {
    @Test
    void leVersioniSiOrdinanoComeIlVersionamentoSemantico() {
        List<String> ordered = List.of("0.1.0-SNAPSHOT", "0.1.0", "0.1.1", "0.2.0-beta.1", "0.2.0-beta.2",
                "0.2.0-beta.10", "0.2.0-rc.1", "0.2.0", "0.10.0", "1.0.0");
        for (int i = 0; i + 1 < ordered.size(); i++) {
            Version a = Version.parse(ordered.get(i));
            Version b = Version.parse(ordered.get(i + 1));
            assertTrue(b.isNewerThan(a), b + " dopo " + a);
            assertTrue(a.compareTo(b) < 0);
        }
        assertEquals(0, Version.parse("1.2").compareTo(Version.parse("1.2.0")));
        assertEquals("1.2.3-beta.1", Version.parse("v1.2.3-beta.1").toString());
    }

    @Test
    void unTestoCheNonEUnaVersioneSiRifiuta() {
        for (String bad : List.of("dev", "1..2", "1.2.3-", "1.2.3-ä", "../1", "1.2.3.4.5")) {
            assertThrows(IllegalArgumentException.class, () -> Version.parse(bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> Version.parse(""));
        assertThrows(IllegalArgumentException.class, () -> Version.parse(null));
    }
}
