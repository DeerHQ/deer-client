package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AiException;
import deer.client.ai.ChatRequest;
import deer.client.app.tools.AdminGuard;
import deer.client.core.AdminPolicy;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** La policy che vieta l'assistente ferma ogni richiesta al modello, da qualunque punto parta. */
class PolicyAiTest {

    @Test
    void conLaPolicyNessunaRichiestaParte() {
        AdminGuard.install(new AdminPolicy(false, Set.of(), false, true, false, false, false, List.of(), List.of()));
        try {
            var call = AiCalls.chat(null, ChatRequest.of(AiCalls.builder().inline("sql", "", "ciao")), null);
            assertTrue(call.isCompletedExceptionally());
            Throwable e = call.handle((r, t) -> t).join();
            assertInstanceOf(AiException.class, e instanceof java.util.concurrent.CompletionException ? e.getCause() : e);
            assertTrue(AiCalls.problem(null).isPresent());
        } finally {
            AdminGuard.install(AdminPolicy.NONE);
        }
    }
}
