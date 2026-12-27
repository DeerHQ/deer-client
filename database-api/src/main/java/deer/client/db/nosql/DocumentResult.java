package deer.client.db.nosql;

import java.util.List;

/**
 * L'esito di un {@link DocumentCommand}.
 *
 * @param documents i documenti restituiti, vuoto per una scrittura
 * @param affected i documenti toccati da una scrittura, o contati; -1 se non si applica
 * @param more vero se ce n'erano altri oltre il limite
 * @param summary una riga da mostrare
 */
public record DocumentResult(List<StoredDocument> documents, long affected, boolean more, String summary) {
    public DocumentResult {
        documents = List.copyOf(documents);
    }
}
