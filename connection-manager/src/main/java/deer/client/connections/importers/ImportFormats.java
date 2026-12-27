package deer.client.connections.importers;

import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * I formati di file di connessioni di altri strumenti che si sanno leggere:
 * quelli generici, che non riguardano un motore (DBeaver, DataGrip), più
 * quelli che i plugin offrono con {@code connectionFileFormats()}. Un formato
 * di un plugin con un id già visto si salta.
 */
public final class ImportFormats {
    private ImportFormats() {}

    /** I formati generici. */
    public static List<ConnectionFileFormat> generic() {
        return List.of(new DbeaverFormat(), new DataGripFormat());
    }

    /** I formati generici seguiti da quelli dei plugin. */
    public static List<ConnectionFileFormat> all(List<DatabasePlugin> plugins) {
        List<ConnectionFileFormat> out = new ArrayList<>(generic());
        Set<String> ids = new HashSet<>();
        out.forEach(f -> ids.add(f.id()));
        for (DatabasePlugin p : plugins == null ? List.<DatabasePlugin>of() : plugins) {
            List<ConnectionFileFormat> formats;
            try {
                formats = p.connectionFileFormats();
            } catch (RuntimeException e) {
                continue;
            }
            for (ConnectionFileFormat f : formats) {
                if (f != null && ids.add(f.id())) {
                    out.add(f);
                }
            }
        }
        return List.copyOf(out);
    }

    /** Il formato con quell'id. */
    public static Optional<ConnectionFileFormat> byId(List<ConnectionFileFormat> formats, String id) {
        return formats.stream().filter(f -> f.id().equals(id)).findFirst();
    }
}
