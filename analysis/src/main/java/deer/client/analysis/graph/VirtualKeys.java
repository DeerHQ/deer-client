package deer.client.analysis.graph;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * Le chiavi esterne virtuali come collegamenti del grafo. Il formato e il
 * file sono uno solo, quello di {@link VirtualKeyStore} ({@code virtual-keys.json}
 * nella cartella dei dati): le chiavi dichiarate dalla griglia valgono anche
 * per la mappa del database e per la ricerca dei percorsi.
 */
public final class VirtualKeys {
    private VirtualKeys() {}

    /** Le chiavi virtuali della connessione, lette dal file condiviso della cartella dei dati. */
    public static List<Link> read(Path dataDirectory, String connectionId) {
        return links(VirtualKeyStore.open(dataDirectory).keys(connectionId));
    }

    /** Le chiavi virtuali come collegamenti; uno schema puntato mancante vale come quello di partenza. */
    public static List<Link> links(Collection<VirtualKey> keys) {
        return keys.stream().map(k -> new Link(k.name(), new TableKey(null, k.schema(), k.table()), k.columns(),
                new TableKey(null, k.refSchema() == null ? k.schema() : k.refSchema(), k.refTable()),
                k.refColumns(), true)).toList();
    }
}
