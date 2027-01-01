package deer.client.db.history;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Map;

/**
 * La storia delle prestazioni di un motore. Restituisce solo SQL: lo esegue
 * l'applicazione, dopo che l'utente ha scelto la fonte. Nessun metodo della
 * fonte {@link Source#FREE} legge qualcosa che richieda una licenza aggiuntiva.
 * Le attività, le diagnosi e i periodi di riferimento sono solo della fonte
 * {@link Source#LICENSED}: per l'altra si rifiutano.
 */
public interface PerformanceHistory {

    /** La fonte dei dati: quella con licenza aggiuntiva o quella libera. */
    enum Source { LICENSED, FREE }

    /** Per che cosa si raggruppa l'attività campionata delle sessioni. */
    enum Dimension { WAIT, QUERY, USER, PROGRAM, OBJECT }

    /** Il nome della fonte, da mostrare sempre accanto ai dati. */
    Explanation name(Source source);

    /** La domanda sulla licenza, prima di qualsiasi lettura della fonte a pagamento. */
    Explanation licenseQuestion();

    /** Che cosa manca quando la fonte non si legge o non ha fotografie. */
    Explanation missing(Source source);

    /**
     * Le fotografie dell'istanza collegata, dalla più vecchia. Colonne: numero, identificativo del database,
     * istanza, ora di fine e ora di avvio ({@code yyyy-MM-dd HH:mm:ss}), tempo del database cumulato in
     * microsecondi.
     */
    String snapshotsSql(Source source);

    /**
     * I totali di un intervallo. Colonne: categoria ({@code TIME}, {@code WAIT}, {@code LOAD}, {@code SQL}),
     * nome, valore. Le categorie TIME, WAIT e SQL sono in secondi.
     */
    String metricsSql(Source source, Interval interval);

    /** Il rapporto scritto dal server, una riga per riga; vuoto se la fonte non ne ha. */
    String reportSql(Source source, Interval interval);

    /**
     * L'attività campionata. Colonne: chiave, etichetta, campioni. Per {@link Dimension#QUERY} la chiave
     * è quella che {@link #planSql} riconosce.
     */
    String activitySql(Source source, Interval interval, Dimension dimension, Map<Dimension, String> filters);

    /** Il piano di allora della query con questa chiave, una riga per riga. */
    String planSql(Source source, Interval interval, String queryKey);

    /** I risultati delle diagnosi dell'intervallo. Colonne: impatto in secondi, tipo, causa, proposta. */
    String findingsSql(Source source, Interval interval);

    /** L'istruzione che crea una fotografia. */
    String createSnapshot(Source source);

    /** L'istruzione che avvia la diagnosi dell'intervallo. */
    String analyze(Source source, Interval interval);

    /** L'istruzione che protegge l'intervallo come periodo di riferimento. */
    String createBaseline(Source source, Interval interval, String name);

    /** I nomi che solo la fonte con licenza legge, per le verifiche. */
    List<String> licensedNames();
}
