package deer.client.db.cloud;

import java.util.List;

/**
 * Il servizio di gestione REST di un database nel cloud: dove sta, con quale ambito si chiede il gettone e quali
 * raccolte di risorse si sfogliano. Le richieste le fa l'applicazione.
 *
 * @param base indirizzo del servizio, senza barra finale
 * @param scope ambito del gettone
 * @param subscriptions percorso e versione dell'elenco degli abbonamenti
 * @param servers percorso e versione, sotto un abbonamento, dei server fra cui trovare quello della connessione
 */
public record ServiceApi(String base, String scope, String subscriptions, String servers, List<Section> sections) {

    public ServiceApi {
        sections = List.copyOf(sections);
    }

    /** Sotto quale risorsa sta una raccolta. */
    public enum Parent {
        SERVER, SUBSCRIPTION, INSTANCE
    }

    /**
     * @param id nome della sezione, da cui si ricava il testo
     * @param collection percorso della raccolta sotto {@code parent}
     * @param template il corpo proposto per una risorsa nuova, vuoto se qui non se ne creano
     * @param costly se creare o cambiare costa
     * @param failover se le risorse hanno il passaggio al secondario
     */
    public record Section(String id, Parent parent, String collection, String version, String template,
            boolean costly, boolean failover) {
    }
}
