package deer.client.connections.importers;

import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.ImportedConnection;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Trasforma le connessioni lette dal file di un altro strumento in profili
 * di Deer Client. Il plugin è quello che il file nomina; altrimenti quello
 * che riconosce l'URL o il nome del driver; se ce n'è più d'uno decide
 * l'utente ({@link PluginChooser}); se nessuno, il generico solo se c'è un
 * URL JDBC. I profili che ne escono non si salvano qui: passano dallo stesso
 * esame di un file di connessioni ({@code ConnectionImport.inspect}).
 *
 * <p>Un profilo non porta mai una password: un URL che ne contiene una non
 * si tiene, le proprietà con un segreto si tolgono. La password che il file
 * aveva in chiaro resta in memoria in {@link Converted#password()}.
 */
public final class ForeignConnections {

    /** Chi sceglie il plugin quando più d'uno riconosce una connessione. */
    @FunctionalInterface
    public interface PluginChooser {
        /**
         * @param connection la connessione letta
         * @param candidates i plugin possibili, almeno due
         * @return il plugin scelto, vuoto per non importarla
         */
        Optional<DatabasePlugin> choose(ImportedConnection connection, List<DatabasePlugin> candidates);
    }

    /** Perché una connessione non diventa un profilo. */
    public enum SkipReason {
        /** Nessun plugin la riconosce e non ha un URL JDBC. */
        NO_PLUGIN,
        /** Più plugin la riconoscono e l'utente non ne ha scelto uno. */
        NOT_CHOSEN
    }

    /**
     * Una connessione diventata profilo.
     *
     * @param source la connessione letta, con la password se il file l'aveva
     * @param profile il profilo, senza segreti
     * @param notes ciò che non si è importato, da dire all'utente
     */
    public record Converted(ImportedConnection source, ConnectionProfile profile, List<Explanation> notes) {
        public Converted {
            notes = List.copyOf(notes);
        }

        /** La password del file, solo in memoria; {@code null} se non c'era. */
        public Secret password() {
            return source.password();
        }
    }

    /** Una connessione che non diventa profilo, e perché. */
    public record Skipped(ImportedConnection source, SkipReason reason) {}

    /** L'esito. */
    public record Result(List<Converted> converted, List<Skipped> skipped) {
        public Result {
            converted = List.copyOf(converted);
            skipped = List.copyOf(skipped);
        }
    }

    private ForeignConnections() {}

    /**
     * Trasforma le connessioni.
     *
     * @param connections le connessioni lette
     * @param plugins i plugin installati
     * @param chooser chi sceglie quando più plugin vanno bene
     */
    public static Result convert(List<ImportedConnection> connections, List<DatabasePlugin> plugins,
            PluginChooser chooser) {
        List<Converted> converted = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        for (ImportedConnection c : connections == null ? List.<ImportedConnection>of() : connections) {
            if (c == null) {
                continue;
            }
            List<DatabasePlugin> candidates = candidates(c, plugins);
            Optional<DatabasePlugin> plugin;
            if (candidates.isEmpty()) {
                skipped.add(new Skipped(c, SkipReason.NO_PLUGIN));
                continue;
            } else if (candidates.size() == 1) {
                plugin = Optional.of(candidates.getFirst());
            } else {
                plugin = chooser == null ? Optional.empty() : chooser.choose(c, candidates);
            }
            if (plugin.isEmpty()) {
                skipped.add(new Skipped(c, SkipReason.NOT_CHOSEN));
                continue;
            }
            List<Explanation> notes = new ArrayList<>(c.notes());
            converted.add(new Converted(c, toProfile(c, plugin.get(), notes), notes));
        }
        return new Result(converted, skipped);
    }

    /**
     * I plugin possibili per una connessione: quello con l'id del file, se
     * installato; altrimenti quelli che riconoscono l'URL o il nome del
     * driver (anche solo la parte prima del punto, {@code nome.variante});
     * il generico solo per un URL JDBC che nessun altro riconosce.
     */
    public static List<DatabasePlugin> candidates(ImportedConnection c, List<DatabasePlugin> plugins) {
        List<DatabasePlugin> all = plugins == null ? List.of() : plugins;
        if (!c.pluginId().isEmpty()) {
            Optional<DatabasePlugin> byId = all.stream().filter(p -> p.id().equals(c.pluginId())).findFirst();
            if (byId.isPresent()) {
                return List.of(byId.get());
            }
        }
        LinkedHashSet<DatabasePlugin> found = new LinkedHashSet<>();
        List<DatabasePlugin> byUrl = PluginMatch.forUrl(all, c.url());
        byUrl.stream().filter(p -> !PluginMatch.isGeneric(p)).forEach(found::add);
        found.addAll(PluginMatch.forName(all, c.driverHint()));
        if (found.isEmpty()) {
            String hint = c.driverHint();
            int cut = indexOfAny(hint, ".-_");
            if (cut > 0) {
                found.addAll(PluginMatch.forName(all, hint.substring(0, cut)));
            }
        }
        if (found.isEmpty()) {
            byUrl.stream().filter(PluginMatch::isGeneric).forEach(found::add);
        }
        return List.copyOf(found);
    }

    /**
     * Il profilo di una connessione per il plugin dato: id nuovo, ambiente
     * di sviluppo, nessun segreto. Le note ricevono ciò che si è tolto.
     */
    public static ConnectionProfile toProfile(ImportedConnection c, DatabasePlugin plugin, List<Explanation> notes) {
        String url = c.url();
        String host = c.host();
        int port = c.port() > 0 && c.port() <= 65_535 ? c.port() : 0;
        String database = c.database();
        if (host.isEmpty() && !url.isEmpty()) {
            Optional<UrlParts> parts = UrlParts.parse(url);
            if (parts.isPresent()) {
                host = parts.get().host();
                port = port == 0 ? parts.get().port() : port;
                database = database.isEmpty() ? parts.get().database() : database;
            }
        }
        if (ClearSecrets.inUrl(url)) {
            notes.add(Explanation.of(ImportProblem.URL_WITH_PASSWORD));
            url = "";
        }
        Map<String, String> props = c.properties();
        if (!ClearSecrets.secretProperties(props).isEmpty()) {
            notes.add(Explanation.of(ImportProblem.SECRET_PROPERTIES,
                    String.join(", ", ClearSecrets.secretProperties(props))));
        }
        ConnectionOptions options = ConnectionOptions.DEFAULTS.withSsh(c.ssh());
        return new ConnectionProfile(UUID.randomUUID().toString(), c.name().isEmpty() ? plugin.displayName() : c.name(),
                plugin.id(), host, port, database, c.user(), url, ClearSecrets.withoutSecretProperties(props),
                Environment.DEV, c.folder(), false, true, false, options);
    }

    private static int indexOfAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }
}
