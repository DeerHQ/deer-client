package deer.client.db.advisor;

import java.util.List;

/**
 * Gli indici mancanti secondo le viste del server.
 *
 * @param since da quando i contatori sono validi, vuoto se non si sa
 * @param indexes i suggerimenti, come li dà il server
 */
public record ServerMissingIndexes(String since, List<MissingIndex> indexes) {
    /** Copia la lista. */
    public ServerMissingIndexes {
        since = since == null ? "" : since;
        indexes = List.copyOf(indexes);
    }
}
