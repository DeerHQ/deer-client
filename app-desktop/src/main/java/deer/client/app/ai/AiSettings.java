package deer.client.app.ai;

import deer.client.ai.AiConfig;
import deer.client.ai.AiEnvironment;
import deer.client.ai.AiProviderKind;
import deer.client.ai.ProviderPreset;
import deer.client.ai.local.LocalAi;
import deer.client.app.AppContext;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La configurazione dell'assistente AI: provider, modello e indirizzo in
 * {@code ai-assistant.json} nella cartella di configurazione; la chiave API
 * solo nell'archivio delle credenziali del sistema, attraverso
 * {@link deer.client.connections.CredentialService}. In alternativa provider
 * e chiave arrivano dalle variabili d'ambiente ({@link AiEnvironment}): le
 * preferenze vincono sul provider, l'archivio sulla chiave. La chiave non si
 * scrive mai su disco in chiaro e non finisce nei log.
 *
 * <p>La configurazione sta in memoria ({@link AiMemory}): chiederla non tocca
 * il disco, e nemmeno {@link #problem}.
 */
public final class AiSettings {
    private static final Logger LOG = LoggerFactory.getLogger(AiSettings.class);
    /** Le variabili d'ambiente lette; si cambiano solo nelle prove. */
    private static volatile AiEnvironment environment = AiEnvironment.system();

    private AiSettings() {}

    /** Per le prove: variabili d'ambiente finte. */
    static void setEnvironment(AiEnvironment env) {
        environment = env == null ? AiEnvironment.system() : env;
    }

    /** Le variabili d'ambiente dell'assistente. */
    public static AiEnvironment environment() {
        return environment;
    }

    /** La configurazione salvata nelle preferenze; quella vuota se non c'è o non si legge. */
    public static AiConfig saved(AppContext app) {
        return app.ai().config().get().orElse(AiConfig.none()).normalized();
    }

    /** La configurazione in uso: quella delle preferenze o, se non c'è, quella dell'ambiente. */
    public static AiConfig load(AppContext app) {
        return environment.resolve(saved(app));
    }

    /**
     * Rende questa la configurazione in uso, subito, e la scrive in sottofondo, senza chiave.
     *
     * @return finisce quando il file è scritto, con l'errore se non si scrive
     */
    public static CompletableFuture<?> save(AppContext app, AiConfig config) {
        return app.ai().config().set(config.normalized());
    }

    /** La chiave del provider: dall'archivio, o dall'ambiente se lì non c'è. Chi la riceve la chiude. */
    public static Optional<Secret> key(AppContext app, ProviderPreset preset) throws CredentialException {
        Optional<Secret> stored = app.credentials().secret(AiConfig.credentialKey(preset)).filter(s -> !s.isEmpty());
        return stored.isPresent() ? stored : environment.key(preset);
    }

    /** La chiave per un protocollo (configurazioni di prima dei preset). */
    public static Optional<Secret> key(AppContext app, AiProviderKind provider) throws CredentialException {
        return key(app, ProviderPreset.forKind(provider));
    }

    /** La chiave per la configurazione in uso. */
    public static Optional<Secret> key(AppContext app, AiConfig config) throws CredentialException {
        return config.provider() == null ? Optional.empty() : key(app, config.presetOrDefault());
    }

    /**
     * Vero se c'è una chiave salvata nell'archivio per il provider (non quella
     * dell'ambiente). L'archivio può essere lento: non sul thread JavaFX.
     */
    public static boolean hasStoredKey(AppContext app, ProviderPreset preset) {
        try {
            return app.credentials().hasStoredSecret(AiConfig.credentialKey(preset));
        } catch (CredentialException e) {
            return false;
        }
    }

    /**
     * Guarda in sottofondo ciò che {@link #problem} non può sapere dalla
     * memoria: se l'archivio ha la chiave, o se il modello sul computer c'è.
     *
     * @return finisce con vero se da adesso {@link #problem} risponde un'altra cosa
     */
    public static CompletableFuture<Boolean> check(AppContext app) {
        AiConfig cfg = load(app);
        Optional<String> before = problem(app);
        return CompletableFuture.supplyAsync(() -> {
            if (cfg.requiresKey()) {
                String key = AiConfig.credentialKey(cfg.presetOrDefault());
                app.ai().lookFor(key, () -> inStore(app, key));
            }
            if (cfg.configured() && cfg.presetOrDefault() == ProviderPreset.DEER_AI) {
                LocalAi.shared().ifPresent(LocalAi::status);
            }
            return !problem(app).equals(before);
        }, app.background());
    }

    /** Senza decifrare: la presenza non chiede la password principale. */
    private static boolean inStore(AppContext app, String key) {
        try {
            return app.credentials().hasSecret(key);
        } catch (CredentialException e) {
            LOG.warn("Archivio delle credenziali non disponibile: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Salva la chiave nell'archivio del sistema: vale subito, e si scrive fuori dal thread JavaFX.
     *
     * @return finisce con l'errore, già mostrato, se l'archivio non la prende: vale fino alla chiusura
     */
    public static CompletableFuture<?> setKey(AppContext app, ProviderPreset preset, Secret key) {
        String name = AiConfig.credentialKey(preset);
        app.ai().keyChanged(name, true);
        return app.saveCredentials(app.credentials().rememberingSecret(name, key, true), "ai.prefs.title");
    }

    /**
     * Cancella la chiave dall'archivio del sistema e dalla memoria.
     *
     * @return finisce con l'errore, già mostrato, se l'archivio non la toglie: la chiave c'è ancora
     */
    public static CompletableFuture<?> clearKey(AppContext app, ProviderPreset preset) {
        String name = AiConfig.credentialKey(preset);
        app.ai().keyChanged(name, false);
        return app.saveCredentials(app.credentials().forgettingSecret(name), "ai.prefs.title")
                .whenComplete((done, e) -> {
                    if (e != null) {
                        app.ai().keyChanged(name, true);
                    }
                });
    }

    /**
     * Il motivo per cui l'assistente non può partire, o vuoto se è pronto: manca
     * il provider, il modello o la chiave. Risponde dalla memoria: finché
     * {@link #check} non ha guardato, una chiave o un modello che mancano li
     * dice la richiesta.
     */
    public static Optional<String> problem(AppContext app) {
        AiConfig cfg = load(app);
        if (!cfg.configured()) {
            return Optional.of(deer.client.app.I18n.t("ai.notConfigured"));
        }
        ProviderPreset preset = cfg.presetOrDefault();
        if (cfg.requiresKey() && environment.keyVariable(preset).isEmpty()
                && !app.ai().hasKey(AiConfig.credentialKey(preset)).orElse(true)) {
            return Optional.of(deer.client.app.I18n.t("ai.noKey"));
        }
        if (preset == ProviderPreset.DEER_AI && !LocalAi.shared()
                .map(l -> l.known().map(LocalAi.Status::ready).orElse(true)).orElse(false)) {
            return Optional.of(deer.client.app.I18n.t("ai.local.notDownloaded"));
        }
        return Optional.empty();
    }

    /** La provenienza da conservare con il messaggio. L'indirizzo di un servizio personalizzato resta privato. */
    static String chatSource(AiConfig cfg) {
        if (cfg.provider() == null || cfg.model() == null || cfg.model().isBlank() || cfg.model().contains("://")) {
            return "";
        }
        String service = cfg.presetOrDefault().displayName();
        return service.isEmpty() ? cfg.model() : cfg.model() + " (" + service + ")";
    }

    /** Il provider e il modello in uso, da mostrare. */
    public static String describe(AiConfig cfg) {
        if (cfg.provider() == null) {
            return "";
        }
        ProviderPreset p = cfg.presetOrDefault();
        String name = p.displayName().isEmpty() ? cfg.baseUrl() : p.displayName();
        return cfg.model() + " (" + name + ")";
    }
}
