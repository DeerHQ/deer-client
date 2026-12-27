package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AiConfig;
import deer.client.ai.ProviderPreset;
import deer.client.app.I18n;
import org.junit.jupiter.api.Test;

class GeneratedSqlTest {
    @Test
    void laQueryGenerataEPrecedutaDaUnCommento() {
        I18n.init("it");
        String text = GeneratedSql.insertion("  select 1;  ", "Anthropic claude-sonnet-5-5", true);
        String[] lines = text.split("\n");
        assertTrue(lines[0].startsWith("-- "));
        assertTrue(lines[0].contains("Anthropic claude-sonnet-5-5"));
        assertEquals("select 1;", lines[1]);
        assertTrue(text.endsWith("\n"));
    }

    @Test
    void laProvenienzaNonIncludeLIndirizzoDelServizioPersonalizzato() {
        AiConfig cfg = AiConfig.of(ProviderPreset.CUSTOM, "modello", "http://localhost:9000/v1");
        assertEquals("modello", AiSettings.chatSource(cfg));
        assertEquals("", AiSettings.chatSource(cfg.withModel(cfg.baseUrl())));
        assertEquals("modello (Ollama)", AiSettings.chatSource(AiConfig.of(ProviderPreset.OLLAMA, "modello", "")));
    }

    @Test
    void unaVecchiaRispostaSenzaModelloConservaSoloLAvviso() {
        I18n.init("it");
        String text = GeneratedSql.mark("select 1", "");
        assertEquals("-- Generata dall'assistente AI, non eseguita: rivedila prima di eseguirla.\nselect 1", text);
    }

    @Test
    void aMetaRigaVaACapoPrimaDelCommento() {
        I18n.init("it");
        assertTrue(GeneratedSql.insertion("select 1", "x", false).startsWith("\n-- "));
    }
}
