package deer.client.app.network;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.PasswordPrompt;
import deer.client.connections.CredentialKeys;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ProxySettings;
import deer.client.core.Secret;
import deer.client.core.SshHop;
import deer.client.core.SshSettings;
import deer.client.engine.RouteSecrets;
import deer.client.platform.CredentialException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * I segreti della strada di rete di una connessione: la password o la
 * passphrase del server SSH, una per ogni jump host, la password del proxy.
 * Ognuno viene dalla memoria della sessione o dall'archivio del sistema,
 * sotto le chiavi della strada ({@link CredentialKeys}: della connessione o
 * del suo profilo di rete), altrimenti si chiede. Mai su disco in chiaro.
 */
public final class RouteSecretsPrompt {
    private RouteSecretsPrompt() {}

    /**
     * Un segreto che la strada vuole.
     *
     * @param key la sua chiave
     * @param header la domanda, se non si trova
     */
    private record Need(String key, String header) {}

    /**
     * I segreti, da usare e poi chiudere. Memoria e archivio si leggono fuori
     * dal thread JavaFX; lì si chiede solo ciò che manca.
     *
     * @param wanted se servono ancora: a un'apertura annullata non si chiedono
     * @return vuoto se l'utente annulla una domanda, o se non servono più
     */
    public static CompletableFuture<Optional<RouteSecrets>> obtain(AppContext app, NetworkProfileStore.Resolved route,
            BooleanSupplier wanted) {
        return obtain(app, route, Map.of(), wanted);
    }

    /**
     * Come sopra, per chi ha già i segreti scritti in una finestra, come la prova di una connessione.
     *
     * @param typed per chiave, ciò che c'è scritto nei campi che l'utente ha toccato: vale al posto di quello
     *     salvato e non si richiede. Un campo svuotato non si legge dall'archivio: il segreto si chiede.
     *     Quelli che finiscono nel risultato si chiudono con lui.
     */
    public static CompletableFuture<Optional<RouteSecrets>> obtain(AppContext app, NetworkProfileStore.Resolved route,
            Map<String, Secret> typed, BooleanSupplier wanted) {
        List<Need> needs = needs(route);
        if (needs.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.of(RouteSecrets.none()));
        }
        Map<String, Secret> found = new ConcurrentHashMap<>();
        CompletableFuture<Boolean> all = app.inBackground(() -> {
            found.putAll(known(needs.stream().map(Need::key).toList(), typed,
                    key -> app.credentials().secret(key)));
            return true;
        });
        for (Need n : needs) {
            all = all.thenCompose(going -> !going || found.containsKey(n.key())
                    ? CompletableFuture.completedFuture(going) : ask(app, n, found, wanted));
        }
        return all.handle((complete, e) -> {
            if (e == null && complete) {
                return Optional.of(secrets(route, found));
            }
            found.values().forEach(Secret::close);
            if (e != null) {
                throw e instanceof CompletionException c ? c : new CompletionException(e);
            }
            return Optional.empty();
        });
    }

    /** L'archivio dei segreti. */
    @FunctionalInterface
    interface Stored {
        Optional<Secret> secret(String key) throws CredentialException;
    }

    /** I segreti che non vanno chiesti: quello scritto nella finestra, altrimenti quello salvato. */
    static Map<String, Secret> known(List<String> keys, Map<String, Secret> typed,
            Stored stored) throws CredentialException {
        Map<String, Secret> known = new HashMap<>();
        for (String key : keys) {
            Secret written = typed.get(key);
            if (written == null) {
                stored.secret(key).ifPresent(s -> known.put(key, s));
            } else if (!written.isEmpty()) {
                known.put(key, written);
            }
        }
        return known;
    }

    private static List<Need> needs(NetworkProfileStore.Resolved route) {
        CredentialKeys.RouteKeys keys = route.keys();
        SshSettings ssh = route.profile().options().ssh();
        List<Need> needs = new ArrayList<>();
        if (ssh.enabled()) {
            for (int i = 0; i < ssh.jumpHosts().size(); i++) {
                SshHop hop = ssh.jumpHosts().get(i);
                if (hop.needsSecret()) {
                    needs.add(new Need(keys.jump(i), hop.auth() == SshSettings.SshAuth.KEY
                            ? I18n.t("tools.ssh.askPassphrase", hop.privateKey())
                            : I18n.t("tools.ssh.askPassword", hop.user(), hop.host())));
                }
            }
            if (ssh.auth() != SshSettings.SshAuth.AGENT) {
                needs.add(new Need(keys.ssh(), ssh.auth() == SshSettings.SshAuth.KEY
                        ? I18n.t("tools.ssh.askPassphrase", ssh.privateKey())
                        : I18n.t("tools.ssh.askPassword", ssh.user(), ssh.host())));
            }
        }
        ProxySettings proxy = route.profile().options().proxy();
        if (proxy.enabled() && proxy.authenticated()) {
            needs.add(new Need(keys.proxy(), I18n.t("conn.proxy.askPassword", proxy.user(), proxy.host())));
        }
        return needs;
    }

    /** Chiede un segreto e lo ricorda; falso se l'utente annulla. */
    private static CompletableFuture<Boolean> ask(AppContext app, Need need, Map<String, Secret> found,
            BooleanSupplier wanted) {
        return app.questions().ask(() -> wanted.getAsBoolean()
                ? PasswordPrompt.ask(need.header(), I18n.t("tools.ssh.save")) : Optional.<PasswordPrompt.Answer>empty())
                .thenCompose(answer -> app.inBackground(() -> {
                    if (answer.isEmpty()) {
                        return false;
                    }
                    Secret secret = answer.get().password();
                    found.put(need.key(), secret);
                    app.credentials().rememberSecret(need.key(), secret, answer.get().save());
                    return true;
                }));
    }

    private static RouteSecrets secrets(NetworkProfileStore.Resolved route, Map<String, Secret> found) {
        CredentialKeys.RouteKeys keys = route.keys();
        List<Secret> jumps = new ArrayList<>();
        if (route.profile().options().ssh().enabled()) {
            for (int i = 0; i < route.profile().options().ssh().jumpHosts().size(); i++) {
                Secret s = found.get(keys.jump(i));
                jumps.add(s == null ? Secret.of("") : s);
            }
        }
        return new RouteSecrets(found.get(keys.ssh()), jumps, found.get(keys.proxy()));
    }

    /**
     * Salva un segreto scritto in una finestra: vale subito per la sessione e,
     * se {@code persist}, va nell'archivio del sistema fuori dal thread JavaFX.
     * Un segreto vuoto lo dimentica.
     *
     * @param failed la chiave del titolo dell'errore, se l'archivio non lo prende
     */
    public static void store(AppContext app, String key, Secret secret, boolean persist, String failed) {
        app.saveCredentials(secret.isEmpty() ? app.credentials().forgettingSecret(key)
                : app.credentials().rememberingSecret(key, secret, persist), failed);
    }
}
