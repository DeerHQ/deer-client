package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.InvisibleIndexTrial.Refusal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InvisibleIndexTrialTest {
    private static ConnectionProfile profile(Environment environment, boolean readOnly) {
        return new ConnectionProfile("p", "prova", "oracle", "localhost", 1521, "x", "u", "", Map.of(), environment,
                "", readOnly, true, false);
    }

    @Test
    void maiInProduzioneInSolaLetturaOConUnaTransazioneAperta() {
        assertEquals(Refusal.PRODUCTION, InvisibleIndexTrial.refusal(profile(Environment.PROD, false), false));
        assertEquals(Refusal.READ_ONLY, InvisibleIndexTrial.refusal(profile(Environment.DEV, true), false));
        assertEquals(Refusal.TRANSACTION, InvisibleIndexTrial.refusal(profile(Environment.DEV, false), true));
        assertNull(InvisibleIndexTrial.refusal(profile(Environment.DEV, false), false));
    }
}
