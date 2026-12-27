package deer.client.ai;

import deer.client.ai.local.LocalAi;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

/** Crea il provider descritto dalla configurazione. */
public final class AiProviders {
    private AiProviders() {}

    /**
     * @param config la configurazione dell'utente
     * @param key la chiave dall'archivio delle credenziali o dall'ambiente, o {@code null}
     * @throws AiException se l'assistente non è configurato o manca la chiave che serve
     */
    public static AiProvider create(AiConfig config, Secret key) throws AiException {
        return create(config, key, null, null);
    }

    /**
     * Per chiedere al servizio il solo elenco dei modelli ({@link AiProvider#models()}):
     * il modello non serve ancora, e quello scritto non conta. Il provider che
     * torna non va usato per generare risposte.
     *
     * @throws AiException se manca il provider, l'indirizzo o la chiave che serve
     */
    public static AiProvider forCatalog(AiConfig config, Secret key) throws AiException {
        AiConfig c = config == null ? AiConfig.none() : config;
        // Un segnaposto valido: l'elenco non lo manda, ma la creazione vuole un nome.
        return create(c.withModel("catalog"), key);
    }

    /**
     * Con un client HTTP e un tempo massimo scelti, per le prove con un server
     * locale; {@code null} per i valori predefiniti.
     */
    public static AiProvider create(AiConfig config, Secret key, HttpClient client, Duration timeout)
            throws AiException {
        AiConfig c = config == null ? AiConfig.none() : config.normalized();
        if (!c.configured()) {
            throw new ExplainedAiException(Explanation.of(AiProblem.NOT_CONFIGURED));
        }
        if (c.requiresKey() && (key == null || key.isEmpty())) {
            throw new ExplainedAiException(Explanation.of(AiProblem.MISSING_KEY));
        }
        HttpClient http = client == null ? HttpAiProvider.defaultClient() : client;
        Duration t = timeout == null ? HttpAiProvider.REQUEST_TIMEOUT : timeout;
        ProviderPreset preset = c.presetOrDefault();
        return switch (c.provider()) {
            case ANTHROPIC -> {
                URI base = AiConfig.checkBaseUrl(c.baseUrl().isBlank() ? preset.defaultBaseUrl() : c.baseUrl(), true);
                yield new AnthropicProvider(http, URI.create(base + "/messages"), c.model(), key, t);
            }
            case OPENAI_COMPATIBLE -> {
                if (preset == ProviderPreset.DEER_AI) {
                    yield local(http, c, t);
                }
                if (c.baseUrl().isBlank()) {
                    throw new ExplainedAiException(Explanation.of(AiProblem.MISSING_URL));
                }
                yield new OpenAiCompatibleProvider(http, preset, c.baseUrl(), c.apiVersion(), c.model(), key, t);
            }
            case GEMINI -> new GeminiProvider(http, c.baseUrl(), c.model(), key, t);
        };
    }

    /** Il modello sul computer: accende il server, se serve, e gli parla con la sua chiave. */
    private static AiProvider local(HttpClient http, AiConfig c, Duration t) throws AiException {
        LocalAi local = LocalAi.shared().orElseThrow(
                () -> new ExplainedAiException(Explanation.of(AiProblem.NO_LOCAL_MODEL)));
        if (!local.status().ready()) {
            throw new ExplainedAiException(Explanation.of(AiProblem.MODEL_NOT_READY, local.model().id()));
        }
        try {
            LocalAi.Endpoint e = local.start();
            return new OpenAiCompatibleProvider(http, ProviderPreset.DEER_AI, e.baseUrl(), "", e.model(), local.key(),
                    t);
        } catch (java.io.IOException e) {
            Object why = Explanation.detail(e);
            throw why instanceof Explanation known
                    ? new ExplainedAiException(known, e) : new AiException((String) why, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExplainedAiException(Explanation.of(AiProblem.INTERRUPTED), e);
        }
    }
}
