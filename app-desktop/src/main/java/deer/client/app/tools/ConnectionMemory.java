package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** Le connessioni da aprire all'avvio e l'esito dell'ultima prova di ognuna, in un file senza segreti. */
public final class ConnectionMemory {
    private ConnectionMemory() {}

    /** L'ultima prova: che cosa è successo e, se è riuscita, la versione del server. */
    record Tested(String outcome, String version) {}

    record Data(List<String> autoOpen, Map<String, Tested> tests) {
        static final Data EMPTY = new Data(List.of(), Map.of());

        Data {
            autoOpen = autoOpen == null ? List.of() : List.copyOf(autoOpen);
            tests = tests == null ? Map.of() : Map.copyOf(tests);
        }

        Data autoOpen(List<String> ids, boolean add) {
            List<String> next = new ArrayList<>(autoOpen);
            next.removeAll(ids);
            if (add) {
                next.addAll(ids);
            }
            return new Data(next, tests);
        }

        /** Un esito riuscito è «✓ versione»; dopo un errore resta la versione vista l'ultima volta. */
        Data tested(String id, String result) {
            Map<String, Tested> next = new LinkedHashMap<>(tests);
            String before = next.containsKey(id) ? next.get(id).version() : "";
            next.put(id, result.startsWith("✓") ? new Tested("✓", result.substring(1).strip())
                    : new Tested(result, before));
            return new Data(autoOpen, next);
        }
    }

    private static JsonFileStore<Data> store(AppContext app) {
        return new JsonFileStore<>(app.platform().directories().config().resolve("connection-memory.json"),
                Data.class);
    }

    static synchronized Data read(AppContext app) {
        try {
            return store(app).read().orElse(Data.EMPTY);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static synchronized Data update(AppContext app, UnaryOperator<Data> change) {
        Data next = change.apply(read(app));
        try {
            store(app).write(next);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return next;
    }

    /** Vero se aprire la connessione chiederebbe qualcosa o userebbe comandi e tunnel: aspetta un gesto. */
    static boolean needsGesture(AppContext app, ConnectionProfile p)
            throws IOException, deer.client.platform.CredentialException {
        NetworkProfileStore.Resolved route = app.networkProfiles().resolve(app.policy().apply(p));
        ConnectionProfile target = route.profile();
        DatabasePlugin plugin = app.plugins().byId(target.driverId()).orElse(null);
        ConnectionOptions options = target.options();
        if (plugin == null || route.network() != null || options.ssh().enabled() || options.proxy().enabled()
                || options.hooks().credentialCommand().present() || options.signIn().token()) {
            return true;
        }
        var saved = app.credentials().password(p);
        saved.ifPresent(s -> s.close());
        return saved.isEmpty() && plugin.usesCredentials(target.customUrl()) && !target.user().isEmpty();
    }

    /** All'avvio si aprono le connessioni scelte che non chiedono niente. */
    public static void openChosen(AppContext app, Consumer<ConnectionProfile> open) {
        Fx.on(app.inBackground(() -> {
            List<String> chosen = read(app).autoOpen();
            List<ConnectionProfile> out = new ArrayList<>();
            for (ConnectionProfile p : app.connections().all()) {
                try {
                    if (chosen.contains(p.id()) && !needsGesture(app, p)) {
                        out.add(p);
                    }
                } catch (IOException | deer.client.platform.CredentialException e) {
                    org.slf4j.LoggerFactory.getLogger(ConnectionMemory.class)
                            .warn("{} non si apre all'avvio: {}", p.name(), Fx.message(e));
                }
            }
            return out;
        }), profiles -> profiles.forEach(open),
                // Un file illeggibile non ferma l'avvio: le connessioni si aprono a mano.
                e -> org.slf4j.LoggerFactory.getLogger(ConnectionMemory.class)
                        .warn("Apertura all'avvio non riuscita: {}", Fx.message(e)));
    }
}
