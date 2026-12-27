package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.ai.PromptTemplate;
import deer.client.app.I18n;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** L'assistente parla la lingua dell'interfaccia. */
class LinguaDellAiTest {
    private static final Map<String, String> NAMES = Map.of("it", "Italian", "en", "English", "es", "Spanish",
            "fr", "French", "de", "German", "pt", "Portuguese");

    @AfterAll
    static void italiano() {
        I18n.init("it");
    }

    @Test
    void ilPromptChiedeLaRispostaNellaLinguaDellInterfaccia() {
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            assertEquals(NAMES.get(lang), AiCalls.answerLanguage(), lang);
        }
    }

    @Test
    void iPromptPropostiSonoTradottiETengonoLeVariabili() {
        I18n.init("it");
        List<PromptTemplate> italian = AiPrefs.defaultPrompts();
        assertEquals(3, italian.size());
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<PromptTemplate> prompts = AiPrefs.defaultPrompts();
            for (int i = 0; i < italian.size(); i++) {
                assertEquals(italian.get(i).variables(), prompts.get(i).variables(), lang);
                if (!lang.equals("it")) {
                    org.junit.jupiter.api.Assertions.assertNotEquals(italian.get(i).name(),
                            prompts.get(i).name(), lang);
                }
            }
        }
    }
}
