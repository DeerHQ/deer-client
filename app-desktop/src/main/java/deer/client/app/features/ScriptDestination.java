package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * La destinazione di uno script scritto da un confronto. Lo script vale solo per il database che
 * è stato confrontato: se la sua connessione non c'è più, o adesso porta altrove, non si apre e non si
 * esegue da nessun'altra parte.
 */
public final class ScriptDestination {
    private ScriptDestination() {}

    /** Il nome da mostrare accanto allo script: connessione, database e schema. */
    public static String name(AppContext app, ConnectionProfile profile, SchemaRef ref) {
        String database = ref.catalog() != null ? ref.catalog() : app.sessions().session(profile.id())
                .map(DatabaseSession::databaseName).orElse(profile.database());
        return Stream.of(profile.name(), database, ref.schema() == null ? "" : ref.schema())
                .filter(s -> !s.isBlank()).collect(Collectors.joining(" · "));
    }

    /**
     * La connessione confrontata com'è salvata adesso; vuota, dopo averlo detto all'utente, se non c'è più o
     * se porta a un altro database. Non ripiega mai su un'altra connessione.
     *
     * @param title il titolo dell'avviso
     */
    public static Optional<ConnectionProfile> find(AppContext app, String title, ConnectionProfile compared) {
        Optional<ConnectionProfile> now = app.connections().byId(compared.id());
        if (now.isEmpty()) {
            Fx.error(title, I18n.t("features.compare.targetGone", compared.name()));
        } else if (!samePlace(compared, now.get())) {
            Fx.error(title, I18n.t("features.compare.targetMoved", compared.name()));
            return Optional.empty();
        }
        return now;
    }

    /**
     * Vero se i due profili portano allo stesso database con lo stesso utente: nome, cartella, ambiente e
     * sola lettura possono cambiare.
     */
    static boolean samePlace(ConnectionProfile a, ConnectionProfile b) {
        ConnectionOptions x = a.options();
        ConnectionOptions y = b.options();
        return a.driverId().equals(b.driverId()) && a.host().equals(b.host()) && a.port() == b.port()
                && a.database().equals(b.database()) && a.user().equals(b.user())
                && a.customUrl().equals(b.customUrl()) && a.properties().equals(b.properties())
                && x.ssh().equals(y.ssh()) && x.proxy().equals(y.proxy())
                && x.networkProfile().equals(y.networkProfile()) && x.defaultCatalog().equals(y.defaultCatalog())
                && x.defaultSchema().equals(y.defaultSchema())
                && x.bootstrapQueries().equals(y.bootstrapQueries());
    }
}
