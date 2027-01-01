package deer.client.app.restore;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.connections.CredentialService;
import deer.client.core.Explanation;
import deer.client.core.JsonFileStore;
import deer.client.core.Secret;
import deer.client.engine.RestoreCopies;
import deer.client.engine.RestoreCopy;
import deer.client.engine.RestoreStore;
import deer.client.platform.CredentialException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Le copie di ripristino di questo computer: impostazioni per connessione, chiave e file cifrati. */
public final class RestoreService {
    private static final Logger LOG = LoggerFactory.getLogger(RestoreService.class);
    private static final String KEY = "restore:key";

    /**
     * Le scelte di una connessione.
     *
     * @param enabled se le copie sono accese
     * @param maxRows righe al massimo per istruzione
     * @param maxMegabytes spazio al massimo per la connessione
     * @param days durata in giorni
     */
    public record Choice(boolean enabled, int maxRows, int maxMegabytes, int days) {
        /** Spenta, con i limiti proposti. */
        public static final Choice OFF = new Choice(false, 10_000, 50, 7);
    }

    /** Il file delle scelte. */
    public record Choices(Map<String, Choice> connections) {
        /** Senza scelte è vuoto. */
        public Choices {
            connections = connections == null ? Map.of() : Map.copyOf(connections);
        }
    }

    private final AppContext app;
    private final JsonFileStore<Choices> file;
    private final RestoreStore store;
    private volatile Map<String, Choice> choices;

    /**
     * @param app l'applicazione
     * @param data la cartella dei dati
     */
    public RestoreService(AppContext app, Path data) {
        this.app = app;
        Path root = data.resolve("restore");
        this.file = new JsonFileStore<>(root.resolve("settings.json"), Choices.class);
        this.store = new RestoreStore(root, this::key);
    }

    /** Vero se la policy dell'amministratore le vieta. */
    public boolean forbidden() {
        return app.policy().forbidRestoreCopies();
    }

    /** Le scelte di una connessione. Legge il disco la prima volta: non dal thread JavaFX. */
    public synchronized Choice choice(String connectionId) {
        if (choices == null) {
            try {
                choices = file.read().map(Choices::connections).orElse(Map.of());
            } catch (IOException e) {
                LOG.warn("Scelte delle copie di ripristino illeggibili: {}", e.getMessage());
                choices = Map.of();
            }
        }
        return choices.getOrDefault(connectionId, Choice.OFF);
    }

    /** Salva le scelte di una connessione. Non dal thread JavaFX. */
    public synchronized void choose(String connectionId, Choice choice) {
        choice(connectionId);
        Map<String, Choice> next = new HashMap<>(choices);
        next.put(connectionId, choice);
        try {
            file.write(new Choices(next));
            choices = Map.copyOf(next);
            store.prune(connectionId, choice.days(), choice.maxMegabytes() * 1024L * 1024);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Le copie ancora valide di una connessione. Non dal thread JavaFX. */
    public List<RestoreCopy> copies(String connectionId) {
        Choice c = choice(connectionId);
        try {
            store.prune(connectionId, c.days(), c.maxMegabytes() * 1024L * 1024);
            return store.list(connectionId);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Cancella le copie di una connessione, o di tutte con {@code null}. Non dal thread JavaFX. */
    public void delete(String connectionId) {
        try {
            if (connectionId == null) {
                store.deleteAll();
            } else {
                store.delete(connectionId);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Chi tiene le copie per le sessioni di una connessione. */
    public RestoreCopies recorder(String connectionId) {
        return new RestoreCopies() {
            @Override
            public Optional<Limits> limits() {
                Choice c = choice(connectionId);
                return c.enabled() && !forbidden()
                        ? Optional.of(new Limits(c.maxRows(), c.maxMegabytes() * 1024L * 1024)) : Optional.empty();
            }

            @Override
            public boolean proceedWithout(Explanation why) {
                CompletableFuture<Boolean> answer = new CompletableFuture<>();
                Fx.later(() -> {
                    try {
                        answer.complete(Fx.confirm(I18n.t("restore.title"),
                                ExplanationTexts.text(why) + "\n\n" + I18n.t("restore.proceed")));
                    } catch (RuntimeException e) {
                        answer.completeExceptionally(e);
                    }
                });
                return answer.join();
            }

            @Override
            public void save(RestoreCopy copy) {
                Choice c = choice(connectionId);
                try {
                    store.save(copy);
                    store.prune(connectionId, c.days(), c.maxMegabytes() * 1024L * 1024);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }

    /** La chiave delle copie, nell'archivio credenziali del sistema; si crea la prima volta. */
    private synchronized byte[] key() {
        CredentialService credentials = app.credentials();
        try {
            Optional<Secret> stored = credentials.secret(KEY);
            if (stored.isPresent()) {
                return Base64.getDecoder().decode(stored.get().reveal());
            }
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            try (Secret secret = Secret.of(Base64.getEncoder().encodeToString(key))) {
                credentials.rememberSecret(KEY, secret, true);
            }
            return key;
        } catch (CredentialException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }
}
