package deer.client.app.simulation;

import deer.client.ai.AiConfig;
import deer.client.ai.ProviderPreset;
import deer.client.app.AppContext;
import deer.client.core.JsonFileStore;
import deer.client.simulation.SimulationSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le impostazioni della simulazione in {@code simulation.json} nella
 * cartella di configurazione: chi inventa le righe (il modello interno o un
 * servizio dell'utente), il servizio, il modello, le righe per tabella e il seme. Nessuna chiave: il modello gira solo su
 * questo computer.
 *
 * @param baseUrl l'indirizzo del servizio compatibile con OpenAI, su questo computer
 * @param model il modello
 * @param rowsPerTable le righe per tabella
 * @param seed il seme
 * @param source chi inventa le righe, o {@code null} se l'utente non ha mai scelto: allora vale il servizio
 *     se un modello c'è, come nei file scritti prima del modello interno, altrimenti il modello interno
 */
public record SimulationPrefs(String baseUrl, String model, int rowsPerTable, long seed, Source source) {
    /** Chi inventa le righe simulate. */
    public enum Source {
        /** Il modello scaricato dall'app, lo stesso di «Correggi». */
        INTERNAL,
        /** Un servizio dell'utente su questo computer, come Ollama. */
        SERVICE
    }

    private static final Logger LOG = LoggerFactory.getLogger(SimulationPrefs.class);
    private static final String FILE = "simulation.json";

    /** Le impostazioni senza una scelta tra modello interno e servizio. */
    public SimulationPrefs(String baseUrl, String model, int rowsPerTable, long seed) {
        this(baseUrl, model, rowsPerTable, seed, null);
    }

    /** Vero se le righe le inventa il modello interno. */
    boolean internal() {
        return source == null ? model.isEmpty() : source == Source.INTERNAL;
    }

    /** Normalizza i valori mancanti. */
    public SimulationPrefs {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? ProviderPreset.OLLAMA.defaultBaseUrl() : baseUrl.strip();
        model = model == null ? "" : model.strip();
        SimulationSettings s = new SimulationSettings(model, rowsPerTable, seed);
        rowsPerTable = s.rowsPerTable();
    }

    /** Il modello interno, venti righe, seme 1; per chi sceglie un servizio, l'indirizzo di Ollama. */
    public static SimulationPrefs defaults() {
        SimulationSettings s = SimulationSettings.defaults();
        return new SimulationPrefs("", "", s.rowsPerTable(), s.seed());
    }

    /** Le impostazioni per il motore. */
    public SimulationSettings settings() {
        return new SimulationSettings(model, rowsPerTable, seed, internal());
    }

    /** La configurazione del servizio: compatibile con OpenAI, senza chiave. */
    public AiConfig config() {
        return AiConfig.of(ProviderPreset.CUSTOM, model, baseUrl);
    }

    private static JsonFileStore<SimulationPrefs> store(AppContext app) {
        Path config = app.platform().directories().config();
        return new JsonFileStore<>(config.resolve(FILE), SimulationPrefs.class);
    }

    /**
     * Le impostazioni salvate, anche se il file aspetta ancora di essere
     * scritto. Se l'utente non ha scelto e l'assistente AI usa un servizio su
     * questo computer, vale il suo. Legge file: non sul thread JavaFX.
     */
    public static SimulationPrefs load(AppContext app) {
        SimulationPrefs p;
        try {
            JsonFileStore<SimulationPrefs> store = store(app);
            Optional<SimulationPrefs> waiting = app.writes().pending(store.file(), SimulationPrefs.class);
            p = waiting.isPresent() ? waiting.get() : store.read().orElse(defaults());
        } catch (IOException e) {
            LOG.warn("{} illeggibile: impostazioni predefinite ({})", FILE, e.getMessage());
            p = defaults();
        }
        return p.withAssistant(deer.client.app.ai.AiSettings.load(app));
    }

    /** Il servizio locale dell'assistente, se l'utente non ha scelto niente per la simulazione. */
    SimulationPrefs withAssistant(AiConfig ai) {
        boolean chosen = source == Source.INTERNAL || !model.isEmpty();
        if (chosen || !ai.configured() || ai.presetOrDefault() == ProviderPreset.DEER_AI
                || !Simulations.local(ai.baseUrl())) {
            return this;
        }
        return new SimulationPrefs(ai.baseUrl(), ai.model(), rowsPerTable, seed, Source.SERVICE);
    }

    /** Salva le impostazioni in sottofondo; l'errore arriva nel future. */
    public static CompletableFuture<?> save(AppContext app, SimulationPrefs prefs) {
        JsonFileStore<SimulationPrefs> store = store(app);
        return app.writes().save(store.file(), prefs, value -> {
            store.write(value);
            return true;
        });
    }
}
