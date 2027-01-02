package deer.client.connections;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** La modifica in blocco dei soli campi scelti: {@code null} lascia il campo com'è. */
public record BulkEdit(Environment environment, String folder, Boolean readOnly, String host, Integer port,
        String database, String user, Boolean autoCommit) {

    public BulkEdit(Environment environment, String folder, Boolean readOnly) {
        this(environment, folder, readOnly, null, null, null, null, null);
    }

    /** I profili che cambiano davvero, già modificati. */
    public List<ConnectionProfile> apply(List<ConnectionProfile> chosen) {
        List<ConnectionProfile> out = new ArrayList<>();
        for (ConnectionProfile p : chosen) {
            ConnectionProfile next = new ConnectionProfile(p.id(), p.name(), p.driverId(),
                    host == null ? p.host() : host, port == null ? p.port() : port,
                    database == null ? p.database() : database, user == null ? p.user() : user, p.customUrl(), p.properties(),
                    environment == null ? p.environment() : environment, folder == null ? p.folder() : folder,
                    readOnly == null ? p.readOnly() : readOnly,
                    autoCommit == null ? p.autoCommit() : autoCommit, p.savePassword(), p.options());
            if (!next.equals(p)) {
                out.add(next);
            }
        }
        return out;
    }

    /** I gruppi di profili che puntano allo stesso database con lo stesso utente. */
    public static List<List<ConnectionProfile>> duplicates(List<ConnectionProfile> all) {
        Map<String, List<ConnectionProfile>> same = new LinkedHashMap<>();
        for (ConnectionProfile p : all) {
            String key = String.join("\n", p.driverId(), p.host().toLowerCase(Locale.ROOT), Integer.toString(p.port()),
                    p.database(), p.user(), p.customUrl());
            same.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
        }
        return same.values().stream().filter(l -> l.size() > 1).toList();
    }
}
