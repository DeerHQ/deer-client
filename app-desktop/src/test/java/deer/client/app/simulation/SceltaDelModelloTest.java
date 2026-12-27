package deer.client.app.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AiConfig;
import deer.client.ai.ProviderPreset;
import deer.client.core.JsonFileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Chi inventa le righe della simulazione: il modello interno o il servizio dell'utente. */
class SceltaDelModelloTest {
    private static final AiConfig NESSUNO = AiConfig.none();

    @TempDir
    Path dir;

    private SimulationPrefs letto(String json) throws Exception {
        Path file = Files.writeString(dir.resolve("simulation.json"), json);
        return new JsonFileStore<>(file, SimulationPrefs.class).read().orElseThrow();
    }

    @Test
    void senzaConfigurazioneValeIlModelloInterno() {
        SimulationPrefs p = SimulationPrefs.defaults().withAssistant(NESSUNO);
        assertTrue(p.internal());
        assertTrue(p.settings().compact(), "il modello interno vuole una tabella alla volta");
    }

    @Test
    void unFileDiPrimaConUnModelloTieneIlSuoServizio() throws Exception {
        SimulationPrefs p = letto("{\"model\":\"llama3.2\",\"rowsPerTable\":7,\"seed\":3}").withAssistant(NESSUNO);
        assertFalse(p.internal());
        assertFalse(p.settings().compact());
        assertEquals("llama3.2", p.model());
    }

    @Test
    void unFileDiPrimaSenzaModelloPassaAlModelloInterno() throws Exception {
        assertTrue(letto("{\"baseUrl\":\"http://localhost:11434/v1\",\"model\":\"\",\"rowsPerTable\":7,\"seed\":3}")
                .withAssistant(NESSUNO).internal());
    }

    @Test
    void ilServizioLocaleDellAssistenteRestaQuelloDellaSimulazione() {
        AiConfig ollama = AiConfig.of(ProviderPreset.OLLAMA, "qwen3", "");
        SimulationPrefs p = SimulationPrefs.defaults().withAssistant(ollama);
        assertFalse(p.internal());
        assertEquals("qwen3", p.model());
        assertTrue(SimulationPrefs.defaults().withAssistant(AiConfig.of(ProviderPreset.DEER_AI, "", "")).internal());
        assertTrue(SimulationPrefs.defaults().withAssistant(AiConfig.of(ProviderPreset.OPENROUTER, "m", ""))
                .internal(), "un servizio in rete non si usa mai");
    }

    @Test
    void laSceltaDellUtenteVinceSullAssistenteERestaNelFile() throws Exception {
        Path file = dir.resolve("scelta.json");
        SimulationPrefs scelto = new SimulationPrefs("", "llama3.2", 7, 3, SimulationPrefs.Source.INTERNAL);
        JsonFileStore<SimulationPrefs> store = new JsonFileStore<>(file, SimulationPrefs.class);
        store.write(scelto);
        SimulationPrefs p = store.read().orElseThrow();
        assertEquals(scelto, p);
        assertSame(p, p.withAssistant(AiConfig.of(ProviderPreset.OLLAMA, "qwen3", "")));
        assertTrue(p.internal(), "il modello di Ollama resta scritto, ma non si usa");
    }
}
