package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import deer.client.engine.PluginRegistry;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Prova la connessione» nomina il motore del profilo, non quello di cui imita il protocollo. */
@Tag(LiveEngine.TAG)
class LiveServerVersionTest {
    @Test
    void laProvaDellaConnessioneNominaIlMotoreGiusto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String name = PluginRegistry.load().byId(engine.id()).orElseThrow().displayName();
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_PASSWORD", ""))) {
            String version = engine.factory().test(engine.profile(), pw);
            System.out.println("MISURA versione " + version);
            // Parola per parola: Oracle 23.26 si presenta come «Oracle AI Database», non «Oracle Database».
            String shown = version.toLowerCase(Locale.ROOT).replace(" ", "");
            for (String word : name.toLowerCase(Locale.ROOT).split(" ")) {
                assertTrue(shown.contains(word), name + ": " + version);
            }
        }
    }
}
