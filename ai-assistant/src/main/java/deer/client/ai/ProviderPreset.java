package deer.client.ai;

import java.util.Locale;
import java.util.Optional;

/**
 * I servizi che le preferenze propongono, ognuno con il protocollo, l'indirizzo
 * predefinito, il modo di mandare la chiave e ciò che sa fare. Un servizio
 * che non è in elenco si usa con {@link #CUSTOM}, a un indirizzo scelto.
 * GitHub Copilot non c'è: il suo accesso OAuth non è nostro.
 */
public enum ProviderPreset {
    /**
     * Il modello di Deer Client sul computer dell'utente (ADR 0029): l'indirizzo e la
     * chiave li dà il server che {@link deer.client.ai.local.LocalAi} accende.
     */
    DEER_AI("deer-ai", "Deer AI SQL", AiProviderKind.OPENAI_COMPATIBLE, "", Auth.BEARER, false, false, false,
            false, "", "deer-ai-sql-1"),
    /** Anthropic, l'API Messages. */
    ANTHROPIC("anthropic", "Anthropic", AiProviderKind.ANTHROPIC, "https://api.anthropic.com/v1", Auth.X_API_KEY,
            true, true, true, true, "ANTHROPIC_API_KEY", AiConfig.DEFAULT_ANTHROPIC_MODEL),
    /** OpenAI. */
    OPENAI("openai", "OpenAI", AiProviderKind.OPENAI_COMPATIBLE, "https://api.openai.com/v1", Auth.BEARER, true,
            true, true, true, "OPENAI_API_KEY", ""),
    /** Ollama su questo computer: nessuna chiave. */
    OLLAMA("ollama", "Ollama", AiProviderKind.OPENAI_COMPATIBLE, "http://localhost:11434/v1", Auth.BEARER, false,
            true, false, false, "", ""),
    /** LM Studio su questo computer: nessuna chiave. */
    LM_STUDIO("lmstudio", "LM Studio", AiProviderKind.OPENAI_COMPATIBLE, "http://localhost:1234/v1", Auth.BEARER,
            false, true, false, false, "", ""),
    /** OpenRouter, che instrada verso molti modelli. */
    OPENROUTER("openrouter", "OpenRouter", AiProviderKind.OPENAI_COMPATIBLE, "https://openrouter.ai/api/v1",
            Auth.BEARER, true, true, true, true, "OPENROUTER_API_KEY", ""),
    /**
     * Azure OpenAI: l'indirizzo è quello del deployment
     * ({@code https://<risorsa>.openai.azure.com/openai/deployments/<deployment>}), la chiave va
     * nell'intestazione {@code api-key} e la versione dell'API nel parametro {@code api-version}.
     */
    AZURE_OPENAI("azure-openai", "Azure OpenAI", AiProviderKind.OPENAI_COMPATIBLE, "", Auth.API_KEY_HEADER, true,
            false, true, true, "AZURE_OPENAI_API_KEY", ""),
    /** Mistral AI. */
    MISTRAL("mistral", "Mistral", AiProviderKind.OPENAI_COMPATIBLE, "https://api.mistral.ai/v1", Auth.BEARER, true,
            true, true, true, "MISTRAL_API_KEY", ""),
    /** Groq. */
    GROQ("groq", "Groq", AiProviderKind.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1", Auth.BEARER, true,
            true, false, true, "GROQ_API_KEY", ""),
    /** Google Gemini, con la sua API nativa. */
    GEMINI("gemini", "Google Gemini", AiProviderKind.GEMINI, "https://generativelanguage.googleapis.com/v1beta",
            Auth.GOOG_API_KEY, true, true, true, true, "GEMINI_API_KEY", ""),
    /** Un servizio compatibile con OpenAI a un indirizzo scelto: anche un server locale. */
    CUSTOM("openai-compatible", "", AiProviderKind.OPENAI_COMPATIBLE, AiConfig.DEFAULT_OPENAI_BASE_URL, Auth.BEARER,
            false, true, false, false, "", "");

    /** Come la chiave arriva al servizio: sempre in un'intestazione. */
    public enum Auth {
        /** {@code x-api-key}, per Anthropic. */
        X_API_KEY,
        /** {@code Authorization: Bearer}. */
        BEARER,
        /** {@code api-key}, per Azure OpenAI. */
        API_KEY_HEADER,
        /** {@code x-goog-api-key}, per Gemini. */
        GOOG_API_KEY
    }

    /** La versione dell'API di Azure OpenAI proposta. */
    public static final String DEFAULT_AZURE_API_VERSION = "2024-10-21";

    private final String id;
    private final String displayName;
    private final AiProviderKind kind;
    private final String defaultBaseUrl;
    private final Auth auth;
    private final boolean requiresKey;
    private final boolean listsModels;
    private final boolean vision;
    private final boolean tools;
    private final String keyVariable;
    private final String defaultModel;

    ProviderPreset(String id, String displayName, AiProviderKind kind, String defaultBaseUrl, Auth auth,
            boolean requiresKey, boolean listsModels, boolean vision, boolean tools, String keyVariable,
            String defaultModel) {
        this.id = id;
        this.displayName = displayName;
        this.kind = kind;
        this.defaultBaseUrl = defaultBaseUrl;
        this.auth = auth;
        this.requiresKey = requiresKey;
        this.listsModels = listsModels;
        this.vision = vision;
        this.tools = tools;
        this.keyVariable = keyVariable;
        this.defaultModel = defaultModel;
    }

    /** L'identificatore stabile, nel file delle preferenze e nella chiave dell'archivio delle credenziali. */
    public String id() {
        return id;
    }

    /** Il nome da mostrare; vuoto per {@link #CUSTOM}, che l'interfaccia chiama a modo suo. */
    public String displayName() {
        return displayName;
    }

    /** Il protocollo. */
    public AiProviderKind kind() {
        return kind;
    }

    /** L'indirizzo proposto; vuoto per Azure, dove dipende dal deployment, e per {@link #DEER_AI}, che lo sceglie da sé. */
    public String defaultBaseUrl() {
        return defaultBaseUrl;
    }

    /** L'intestazione della chiave. */
    public Auth auth() {
        return auth;
    }

    /** Vero se il servizio non funziona senza chiave. */
    public boolean requiresKey() {
        return requiresKey;
    }

    /** Vero se il servizio elenca i suoi modelli. */
    public boolean listsModels() {
        return listsModels;
    }

    /** Vero se i modelli del servizio leggono le immagini, di solito: le preferenze lo possono cambiare. */
    public boolean vision() {
        return vision;
    }

    /** Vero se i modelli del servizio chiamano strumenti, di solito: le preferenze lo possono cambiare. */
    public boolean tools() {
        return tools;
    }

    /** La variabile d'ambiente della chiave di questo servizio; vuota se non ce n'è una d'uso comune. */
    public String keyVariable() {
        return keyVariable;
    }

    /** Il modello proposto; vuoto se si sceglie dall'elenco del servizio. */
    public String defaultModel() {
        return defaultModel;
    }

    /** Il preset con questo identificatore, senza distinguere maiuscole. */
    public static Optional<ProviderPreset> byId(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        String wanted = id.strip().toLowerCase(Locale.ROOT);
        for (ProviderPreset p : values()) {
            if (p.id.equals(wanted) || p.name().toLowerCase(Locale.ROOT).equals(wanted)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    /** Il preset di una configurazione salvata prima che i preset esistessero. */
    public static ProviderPreset forKind(AiProviderKind kind) {
        return switch (kind) {
            case ANTHROPIC -> ANTHROPIC;
            case OPENAI_COMPATIBLE -> CUSTOM;
            case GEMINI -> GEMINI;
        };
    }
}
