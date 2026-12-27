package deer.client.ai;

import deer.client.core.Explanation;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * La configurazione dell'assistente scelta dall'utente nelle preferenze. Non
 * contiene la chiave: quella sta nell'archivio delle credenziali del sistema,
 * sotto {@link #credentialKey(ProviderPreset)}.
 *
 * @param provider il protocollo, o {@code null} se l'assistente non è configurato
 * @param model il modello
 * @param baseUrl l'indirizzo del servizio; per Anthropic e Gemini vale quello del preset se vuoto
 * @param preset l'identificatore del {@link ProviderPreset}; vuoto per le configurazioni di prima, che
 *     lo ricavano dal protocollo
 * @param apiVersion la versione dell'API, per Azure OpenAI; vuota altrimenti
 * @param vision vero se il modello legge le immagini; {@code null} per il valore del preset
 * @param tools vero se il modello chiama strumenti; {@code null} per il valore del preset
 */
public record AiConfig(AiProviderKind provider, String model, String baseUrl, String preset, String apiVersion,
        Boolean vision, Boolean tools) {
    /** Il modello Anthropic predefinito. */
    public static final String DEFAULT_ANTHROPIC_MODEL = "claude-sonnet-5-5";
    /** I modelli Anthropic proposti nelle preferenze; si può scriverne un altro. */
    public static final List<String> ANTHROPIC_MODELS = List.of(DEFAULT_ANTHROPIC_MODEL, "claude-opus-5-5",
            "claude-haiku-5-5");
    /** L'indirizzo proposto per un servizio compatibile con OpenAI: un server locale sulla porta di Ollama. */
    public static final String DEFAULT_OPENAI_BASE_URL = "http://localhost:11434/v1";

    /** Una configurazione col protocollo, senza preset: quello si ricava dal protocollo. */
    public AiConfig(AiProviderKind provider, String model, String baseUrl) {
        this(provider, model, baseUrl, "", "", null, null);
    }

    /** L'assistente non configurato. */
    public static AiConfig none() {
        return new AiConfig(null, "", "");
    }

    /** Una configurazione per un preset, con i suoi valori predefiniti. */
    public static AiConfig of(ProviderPreset preset, String model, String baseUrl) {
        return new AiConfig(preset.kind(), model, baseUrl, preset.id(), "", null, null).normalized();
    }

    /** Il preset: quello salvato, o quello del protocollo per le configurazioni di prima. */
    public ProviderPreset presetOrDefault() {
        return ProviderPreset.byId(preset).filter(p -> provider == null || p.kind() == provider)
                .orElseGet(() -> provider == null ? ProviderPreset.CUSTOM : ProviderPreset.forKind(provider));
    }

    /** Riempie i campi mancanti con i valori predefiniti del preset. */
    public AiConfig normalized() {
        if (provider == null) {
            return new AiConfig(null, model == null ? "" : model.strip(), baseUrl == null ? "" : baseUrl.strip(),
                    "", "", null, null);
        }
        ProviderPreset p = presetOrDefault();
        String m = model == null ? "" : model.strip();
        String url = baseUrl == null ? "" : baseUrl.strip();
        String version = apiVersion == null ? "" : apiVersion.strip();
        if (m.isEmpty()) {
            m = p.defaultModel();
        }
        if (url.isEmpty()) {
            url = p.defaultBaseUrl();
        }
        if (p == ProviderPreset.AZURE_OPENAI && version.isEmpty()) {
            version = ProviderPreset.DEFAULT_AZURE_API_VERSION;
        }
        return new AiConfig(provider, m, url, p.id(), version, vision, tools);
    }

    /** Vero se c'è un provider e un modello. La chiave si controlla a parte. */
    public boolean configured() {
        return provider != null && model != null && !model.isBlank();
    }

    /** Vero se il provider non funziona senza chiave. */
    public boolean requiresKey() {
        return provider != null && presetOrDefault().requiresKey();
    }

    /** Vero se si possono allegare immagini. */
    public boolean supportsVision() {
        return provider != null && (vision != null ? vision : presetOrDefault().vision());
    }

    /** Vero se il modello può chiamare gli strumenti dell'assistente. */
    public boolean supportsTools() {
        return provider != null && (tools != null ? tools : presetOrDefault().tools());
    }

    /** La stessa configurazione con un altro modello. */
    public AiConfig withModel(String newModel) {
        return new AiConfig(provider, newModel, baseUrl, preset, apiVersion, vision, tools);
    }

    /** La chiave, nell'archivio delle credenziali, della chiave API di un protocollo (configurazioni di prima). */
    public static String credentialKey(AiProviderKind provider) {
        return credentialKey(ProviderPreset.forKind(provider));
    }

    /** La chiave, nell'archivio delle credenziali, della chiave API di un servizio. */
    public static String credentialKey(ProviderPreset preset) {
        return "deer-client-ai:" + preset.id();
    }

    /**
     * Controlla un indirizzo di servizio: deve essere {@code http} o
     * {@code https}; {@code http} in chiaro è accettato solo verso questo
     * computer quando si manda una chiave.
     *
     * @param withKey vero se la richiesta porterà una chiave
     * @return l'indirizzo, senza la barra finale
     * @throws AiException se l'indirizzo non va bene
     */
    public static URI checkBaseUrl(String baseUrl, boolean withKey) throws AiException {
        URI uri;
        try {
            uri = URI.create(baseUrl == null ? "" : baseUrl.strip().replaceAll("/+$", ""));
        } catch (IllegalArgumentException e) {
            // Il messaggio del JDK ripete l'indirizzo intero, con l'eventuale password: si dice solo dove.
            int at = e.getCause() instanceof URISyntaxException s ? s.getIndex() : -1;
            throw new ExplainedAiException(at < 0
                    ? Explanation.of(AiProblem.INVALID_URL) : Explanation.of(AiProblem.INVALID_URL_AT, at + 1));
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
            throw new ExplainedAiException(Explanation.of(AiProblem.URL_NOT_HTTP));
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null) {
            throw new ExplainedAiException(Explanation.of(AiProblem.URL_WITH_CREDENTIALS));
        }
        if (withKey && scheme.equals("http") && !loopback(uri.getHost())) {
            throw new ExplainedAiException(Explanation.of(AiProblem.KEY_IN_CLEAR));
        }
        return uri;
    }

    /** Vero se l'host è questo computer. */
    public static boolean loopback(String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("[::1]") || h.equals("::1");
    }
}
