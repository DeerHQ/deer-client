package deer.client.ai;

import deer.client.core.Secret;
import java.util.Map;
import java.util.Optional;

/**
 * Provider, modello, indirizzo e chiave dalle variabili d'ambiente, per chi
 * non vuole salvarli nelle preferenze (per esempio su una macchina di
 * lavoro condivisa). Le variabili:
 *
 * <ul>
 *   <li>{@code DEER_AI_PROVIDER}: l'identificatore di un {@link ProviderPreset}
 *       ({@code anthropic}, {@code openai}, {@code ollama}, {@code lmstudio},
 *       {@code openrouter}, {@code azure-openai}, {@code mistral}, {@code groq},
 *       {@code gemini}, {@code openai-compatible}); vale solo se nelle preferenze
 *       non c'è un provider;</li>
 *   <li>{@code DEER_AI_MODEL}, {@code DEER_AI_BASE_URL}, {@code DEER_AI_API_VERSION}:
 *       modello, indirizzo e versione dell'API di Azure, con il provider dell'ambiente;</li>
 *   <li>{@code DEER_AI_API_KEY}, o la variabile d'uso comune del servizio
 *       ({@link ProviderPreset#keyVariable()}, per esempio {@code ANTHROPIC_API_KEY}):
 *       la chiave, usata solo se l'archivio delle credenziali non ne ha una.</li>
 * </ul>
 *
 * <p>Il client non scrive mai questi valori su disco né nei log.
 */
public final class AiEnvironment {
    /** Il provider. */
    public static final String PROVIDER = "DEER_AI_PROVIDER";
    /** Il modello. */
    public static final String MODEL = "DEER_AI_MODEL";
    /** L'indirizzo del servizio. */
    public static final String BASE_URL = "DEER_AI_BASE_URL";
    /** La versione dell'API, per Azure OpenAI. */
    public static final String API_VERSION = "DEER_AI_API_VERSION";
    /** La chiave, per qualunque servizio. */
    public static final String API_KEY = "DEER_AI_API_KEY";

    private final Map<String, String> env;

    /** @param env le variabili, di solito {@link System#getenv()} */
    public AiEnvironment(Map<String, String> env) {
        this.env = env == null ? Map.of() : env;
    }

    /** Le variabili di questo processo. */
    public static AiEnvironment system() {
        return new AiEnvironment(System.getenv());
    }

    private Optional<String> get(String name) {
        String v = env.get(name);
        return v == null || v.isBlank() ? Optional.empty() : Optional.of(v.strip());
    }

    /**
     * La configurazione da usare: quella delle preferenze se ha un provider,
     * altrimenti quella dell'ambiente, se c'è.
     */
    public AiConfig resolve(AiConfig saved) {
        AiConfig s = saved == null ? AiConfig.none() : saved;
        if (s.provider() != null) {
            return s.normalized();
        }
        Optional<ProviderPreset> preset = get(PROVIDER).flatMap(ProviderPreset::byId);
        if (preset.isEmpty()) {
            return s.normalized();
        }
        return new AiConfig(preset.get().kind(), get(MODEL).orElse(""), get(BASE_URL).orElse(""), preset.get().id(),
                get(API_VERSION).orElse(""), null, null).normalized();
    }

    /** Vero se la configurazione viene dall'ambiente e non dalle preferenze. */
    public boolean fromEnvironment(AiConfig saved) {
        return (saved == null || saved.provider() == null) && get(PROVIDER).flatMap(ProviderPreset::byId).isPresent();
    }

    /** Il nome della variabile da cui verrebbe la chiave del servizio, se è impostata. */
    public Optional<String> keyVariable(ProviderPreset preset) {
        if (get(API_KEY).isPresent()) {
            return Optional.of(API_KEY);
        }
        String own = preset.keyVariable();
        return !own.isEmpty() && get(own).isPresent() ? Optional.of(own) : Optional.empty();
    }

    /** La chiave del servizio dall'ambiente; chi la riceve la chiude dopo l'uso. */
    public Optional<Secret> key(ProviderPreset preset) {
        return keyVariable(preset).flatMap(this::get).map(Secret::of);
    }
}
