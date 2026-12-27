package deer.client.app.features;

import deer.client.core.ConnectionProfile;
import java.util.concurrent.CompletableFuture;

/**
 * Chi cerca gli oggetti di una connessione per nome. L'implementazione
 * {@link MetadataSearchProvider} percorre il catalogo con le API dei
 * metadati; un motore può fornirne una più rapida.
 */
public interface SearchProvider {

    /** Chi riceve i risultati. */
    interface Sink {
        /**
         * Riceve un risultato, da qualsiasi thread.
         *
         * @return falso per fermare la ricerca (limite raggiunto o annullata)
         */
        boolean accept(SearchHit hit);

        /** Vero se la ricerca è stata annullata: chi cerca lo controlla spesso e si ferma. */
        boolean cancelled();
    }

    /**
     * Cerca nella connessione. Si chiama dal thread dell'interfaccia (aprire
     * la connessione può chiedere la password); il lavoro avviene altrove.
     *
     * @return un future che si completa quando la ricerca finisce, anche se fermata
     */
    CompletableFuture<Void> search(ConnectionProfile profile, SearchQuery query, Sink sink);
}
