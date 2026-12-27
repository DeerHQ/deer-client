package deer.client.engine;

import deer.client.db.nosql.NoSqlPlugin;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * I plugin dei motori non SQL inclusi nell'applicazione, trovati con
 * {@link ServiceLoader} (ADR 0026). Sta accanto a {@link PluginRegistry}:
 * un id non può stare in tutti e due, e quello SQL vince.
 */
public final class NoSqlRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(NoSqlRegistry.class);

    private final List<NoSqlPlugin> plugins = new CopyOnWriteArrayList<>();
    private final PluginRegistry sql;

    public NoSqlRegistry(List<NoSqlPlugin> plugins, PluginRegistry sql) {
        this.sql = sql;
        plugins.forEach(this::register);
    }

    /** I plugin inclusi nell'applicazione. */
    public static NoSqlRegistry load(PluginRegistry sql) {
        List<NoSqlPlugin> found = new ArrayList<>();
        ServiceLoader.load(NoSqlPlugin.class).forEach(found::add);
        return new NoSqlRegistry(found, sql);
    }

    /**
     * Aggiunge un plugin dopo l'avvio (le prove lo usano per i motori finti).
     * Un id già preso, da un plugin SQL o non SQL, si ignora con un avviso.
     */
    public void register(NoSqlPlugin plugin) {
        if (sql.byId(plugin.id()).isPresent() || byId(plugin.id()).isPresent()) {
            LOG.warn("Plugin non SQL ignorato: l'id {} è già usato", plugin.id());
            return;
        }
        plugins.add(plugin);
    }

    /** I plugin, in ordine di nome. */
    public List<NoSqlPlugin> all() {
        return plugins.stream().sorted(Comparator.comparing(NoSqlPlugin::displayName)).toList();
    }

    public Optional<NoSqlPlugin> byId(String id) {
        return plugins.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** Vero se il profilo con questo driver è di un motore non SQL. */
    public boolean handles(String driverId) {
        return byId(driverId).isPresent();
    }
}
