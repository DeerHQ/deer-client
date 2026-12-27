package deer.client.app.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import deer.client.core.Secret;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Quali segreti della strada non si chiedono: quelli scritti nella finestra valgono al posto dei salvati. */
class RouteSecretsPromptTest {

    @Test
    void quelloScrittoNellaFinestraValeEQuelloSvuotatoSiChiede() throws Exception {
        Secret typed = Secret.of("scritto");
        Secret saved = Secret.of("salvato");
        List<String> read = new ArrayList<>();

        Map<String, Secret> known = RouteSecretsPrompt.known(List.of("proxy", "ssh", "jump"),
                Map.of("proxy", typed, "ssh", Secret.of("")), key -> {
                    read.add(key);
                    return Optional.of(saved);
                });

        assertSame(typed, known.get("proxy"));
        assertSame(saved, known.get("jump"));
        assertEquals(2, known.size(), "il campo svuotato resta da chiedere");
        assertEquals(List.of("jump"), read);
    }
}
