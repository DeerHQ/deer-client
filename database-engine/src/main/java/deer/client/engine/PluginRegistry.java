package deer.client.engine;

import deer.client.db.DatabasePlugin;
import deer.client.engine.plugins.ExternalPlugin;
import deer.client.engine.plugins.ExternalPluginLoader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * I plugin dei database disponibili: quelli inclusi, trovati con
 * {@link ServiceLoader}, e quelli esterni, caricati con PF4J dalla cartella
 * dei plugin ({@link ExternalPluginLoader}). Se un plugin esterno offre un
 * database con l'id di uno incluso, vince quello incluso.
 */
public final class PluginRegistry implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(PluginRegistry.class);

    private final List<DatabasePlugin> plugins;
    private final List<ExternalPlugin> external;
    /** Chiude i class loader dei plugin esterni; si esegue una volta sola. */
    private final AtomicReference<Runnable> release;

    public PluginRegistry(List<DatabasePlugin> plugins) {
        this(plugins, List.of());
    }

    /**
     * @param plugins i database disponibili
     * @param external l'esito del caricamento dei plugin esterni, anche di quelli bloccati
     */
    public PluginRegistry(List<DatabasePlugin> plugins, List<ExternalPlugin> external) {
        this(plugins, external, () -> { });
    }

    private PluginRegistry(List<DatabasePlugin> plugins, List<ExternalPlugin> external, Runnable release) {
        this.plugins = plugins.stream().sorted(Comparator.comparing(DatabasePlugin::displayName)).toList();
        this.external = List.copyOf(external);
        this.release = new AtomicReference<>(release);
    }

    /** Solo i plugin inclusi nell'applicazione. */
    public static PluginRegistry load() {
        return new PluginRegistry(builtIn());
    }

    /** I plugin inclusi più quelli esterni della cartella descritta da {@code config}. */
    public static PluginRegistry load(ExternalPluginLoader.Config config) {
        List<DatabasePlugin> builtIn = builtIn();
        Set<String> ids = new HashSet<>();
        builtIn.forEach(p -> ids.add(p.id()));
        ExternalPluginLoader.Result result;
        try {
            result = ExternalPluginLoader.load(config, ids);
        } catch (RuntimeException | LinkageError e) {
            LOG.error("Plugin esterni non caricati", e);
            result = ExternalPluginLoader.Result.empty();
        }
        List<DatabasePlugin> all = new ArrayList<>(builtIn);
        all.addAll(result.plugins());
        return new PluginRegistry(all, result.report(), result.release());
    }

    private static List<DatabasePlugin> builtIn() {
        List<DatabasePlugin> found = new ArrayList<>();
        ServiceLoader.load(DatabasePlugin.class).forEach(found::add);
        return found;
    }

    public List<DatabasePlugin> all() {
        return plugins;
    }

    public Optional<DatabasePlugin> byId(String id) {
        return plugins.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** L'id del plugin che apre qualunque URL JDBC con un driver scelto dall'utente. */
    public static final String GENERIC_ID = "generic";

    /**
     * I plugin che sanno aprire l'URL: per un URL JDBC quelli che lo accettano
     * ({@code acceptsUrl}) o, se nessuno, quelli che conoscono il
     * sottoprotocollo; per un URL come {@code schema://server/db} quelli che
     * conoscono lo schema ({@code knownNames}). Il generico solo se nessun
     * altro va bene e l'URL è JDBC. Più di uno: sceglie l'utente.
     */
    public List<DatabasePlugin> candidatesForUrl(String url) {
        return candidatesForUrl(plugins, url);
    }

    /** I plugin che chiamano il motore con questo nome, o con questo id; mai il generico. */
    public List<DatabasePlugin> candidatesForName(String name) {
        return candidatesForName(plugins, name);
    }

    /** Come {@link #candidatesForUrl(String)}, su una lista di plugin. */
    public static List<DatabasePlugin> candidatesForUrl(List<DatabasePlugin> plugins, String url) {
        if (url == null || url.isBlank()) {
            return List.of();
        }
        String u = url.strip();
        String lower = u.toLowerCase(java.util.Locale.ROOT);
        boolean jdbc = lower.startsWith("jdbc:");
        List<DatabasePlugin> out = new ArrayList<>();
        if (jdbc) {
            for (DatabasePlugin p : plugins) {
                if (!GENERIC_ID.equals(p.id()) && accepts(p, u)) {
                    out.add(p);
                }
            }
            int colon = lower.indexOf(':', 5);
            if (out.isEmpty() && colon > 5) {
                out.addAll(candidatesForName(plugins, lower.substring(5, colon)));
            }
        } else {
            int end = lower.indexOf("://");
            String scheme = end > 0 ? lower.substring(0, end) : "";
            int plus = scheme.indexOf('+');
            out.addAll(candidatesForName(plugins, plus > 0 ? scheme.substring(0, plus) : scheme));
        }
        if (out.isEmpty() && jdbc) {
            plugins.stream().filter(p -> GENERIC_ID.equals(p.id())).findFirst().ifPresent(out::add);
        }
        return List.copyOf(out);
    }

    /** Come {@link #candidatesForName(String)}, su una lista di plugin. */
    public static List<DatabasePlugin> candidatesForName(List<DatabasePlugin> plugins, String name) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        String n = name.strip();
        return plugins.stream().filter(p -> !GENERIC_ID.equals(p.id()))
                .filter(p -> p.id().equalsIgnoreCase(n) || p.knownNames().stream().anyMatch(k -> k.equalsIgnoreCase(n)))
                .toList();
    }

    private static boolean accepts(DatabasePlugin p, String url) {
        try {
            return p.acceptsUrl(url);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** I plugin esterni trovati nella cartella, con lo stato di ciascuno. */
    public List<ExternalPlugin> external() {
        return external;
    }

    /** Vero se il database viene da un plugin esterno. */
    public boolean isExternal(String id) {
        return external.stream().anyMatch(e -> e.databaseIds().contains(id));
    }

    /**
     * Ferma i plugin esterni e chiude i loro class loader, che tengono aperte
     * le copie dei file nella cartella di lavoro: su Windows un file aperto
     * non si cancella. Le sessioni aperte con un plugin esterno vanno chiuse
     * prima; dopo, i database esterni di questo registro non si usano più.
     * I plugin inclusi non hanno nulla da chiudere. Chiamarlo due volte non
     * fa nulla.
     */
    @Override
    public void close() {
        Runnable pending = release.getAndSet(null);
        if (pending != null) {
            pending.run();
        }
    }
}
