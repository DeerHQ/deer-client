package deer.client.connections.importers;

import deer.client.core.ConnectionProfile;
import deer.client.db.ImportedConnection;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Abbina le voci di un file di sole password (server, porta, database,
 * utente, password; {@code *} vale per tutti) ai profili che esistono già.
 * Per ogni profilo vale la prima voce che lo descrive, come fanno i client
 * che leggono quei file. Le voci che non descrivono nessun profilo e non
 * hanno caratteri jolly si possono proporre come profili nuovi.
 *
 * <p>Qui non si salva niente e non si mostra nessuna password: chi chiama
 * mostra gli abbinamenti e salva solo dopo una conferma.
 */
public final class PasswordMatches {

    /**
     * Un profilo con la voce che gli dà la password.
     *
     * @param profile il profilo
     * @param entry la voce del file
     */
    public record Match(ConnectionProfile profile, ImportedConnection entry) {
        /** Come mostrare la voce, senza la password: {@code server:porta/database utente}. */
        public String describeEntry() {
            return describe(entry);
        }
    }

    /**
     * L'esito.
     *
     * @param matches i profili con la loro voce, nell'ordine dei profili
     * @param creatable le voci senza profilo e senza jolly, da proporre come profili nuovi
     * @param unused le altre voci senza profilo
     */
    public record Plan(List<Match> matches, List<ImportedConnection> creatable, List<ImportedConnection> unused) {
        public Plan {
            matches = List.copyOf(matches);
            creatable = List.copyOf(creatable);
            unused = List.copyOf(unused);
        }
    }

    private PasswordMatches() {}

    /**
     * Abbina le voci ai profili.
     *
     * @param profiles i profili esistenti
     * @param entries le voci del file, nell'ordine del file
     * @param defaultPort la porta predefinita di un driver, per i profili con porta 0
     */
    public static Plan plan(List<ConnectionProfile> profiles, List<ImportedConnection> entries,
            ToIntFunction<String> defaultPort) {
        List<ImportedConnection> usable = entries.stream()
                .filter(e -> e.password() != null && !e.password().isEmpty()).toList();
        List<Match> matches = new ArrayList<>();
        Map<ImportedConnection, Boolean> used = new IdentityHashMap<>();
        for (ConnectionProfile p : profiles) {
            for (ImportedConnection e : usable) {
                if (matches(e, p, defaultPort)) {
                    matches.add(new Match(p, e));
                    used.put(e, Boolean.TRUE);
                    break;
                }
            }
        }
        List<ImportedConnection> creatable = new ArrayList<>();
        List<ImportedConnection> unused = new ArrayList<>();
        for (ImportedConnection e : usable) {
            if (used.containsKey(e)) {
                continue;
            }
            if (concrete(e)) {
                creatable.add(e);
            } else {
                unused.add(e);
            }
        }
        return new Plan(matches, creatable, unused);
    }

    /** Vero se la voce descrive il profilo. */
    public static boolean matches(ImportedConnection e, ConnectionProfile p, ToIntFunction<String> defaultPort) {
        if (!e.pluginId().isEmpty() && !e.pluginId().equals(p.driverId())) {
            return false;
        }
        if (p.host().isEmpty()) {
            return false;
        }
        if (!ImportedConnection.wildcard(e.host()) && !e.host().equalsIgnoreCase(p.host())) {
            return false;
        }
        if (e.port() > 0) {
            int port = p.port() > 0 ? p.port() : defaultPort.applyAsInt(p.driverId());
            if (port != e.port()) {
                return false;
            }
        }
        if (!ImportedConnection.wildcard(e.database()) && !e.database().equals(p.database())) {
            return false;
        }
        return ImportedConnection.wildcard(e.user()) || (!p.user().isEmpty() && e.user().equals(p.user()));
    }

    /** Vero se la voce descrive una sola connessione: server, utente e database senza jolly. */
    public static boolean concrete(ImportedConnection e) {
        return !e.host().isEmpty() && !ImportedConnection.wildcard(e.host()) && e.port() >= 0
                && !ImportedConnection.wildcard(e.database()) && !e.database().isEmpty()
                && !e.user().isEmpty() && !ImportedConnection.wildcard(e.user());
    }

    /** La voce senza la password: {@code server:porta/database utente}. */
    public static String describe(ImportedConnection e) {
        String port = e.port() < 0 ? ":*" : e.port() == 0 ? "" : ":" + e.port();
        return e.host() + port + "/" + e.database() + " " + e.user();
    }
}
