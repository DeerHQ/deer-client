package deer.client.platform.linux;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LinuxProcessArgumentsTest {
    @Test
    void tieneSpaziAccentiEArgomentiVuoti() {
        assertArrayEquals(new String[] {"-Dprova=due parole", "", "città", ""},
                parse("java\0-Dprova=due parole\0\0città\0\0").orElseThrow());
    }

    @Test
    void senzaArgomentiNonNeInventa() {
        assertTrue(parse("java\0").isEmpty());
        assertTrue(parse("").isEmpty());
    }

    private static Optional<String[]> parse(String commandLine) {
        return LinuxProcessArguments.parse(commandLine.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }
}
