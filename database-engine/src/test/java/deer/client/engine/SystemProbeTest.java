package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class SystemProbeTest {
    @Test
    void nessunaLetturaScrive() {
        for (SystemProbe probe : SystemProbe.values()) {
            assertFalse(probe.command().matches("(?s).*(>|\\brm\\b|\\$|`|crontab -[er]).*"), probe.command());
        }
    }
}
