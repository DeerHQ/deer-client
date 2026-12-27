package deer.client.simulation;

import deer.client.db.TableInfo;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;

/**
 * Da dove arriva la struttura delle tabelle: il catalogo della connessione,
 * letto dalla connessione dei metadati. Mai una riga di dati.
 */
@FunctionalInterface
public interface SchemaSource {
    /**
     * La struttura di una tabella.
     *
     * @param schema lo schema scritto nell'istruzione, o {@code null} per quello in uso
     * @param name il nome della tabella
     * @return la struttura, o vuoto se la tabella non c'è nel catalogo; fallisce se il catalogo non si legge
     */
    CompletableFuture<Optional<TableInfo>> table(String schema, String name);

    /**
     * Le righe della tabella vera secondo le statistiche del catalogo,
     * lette dalla connessione dei metadati: mai dalla connessione dell'editor
     * e mai contando le righe. Il motore le chiede una volta, quando genera
     * la tabella. Il predefinito non dà stime: la simulazione resta sui
     * numeri del campione.
     *
     * @param table la tabella, com'è arrivata da {@link #table}
     * @return la stima; vuota se il motore non la dà. Una stima che non è
     *     maggiore di zero (statistiche mai raccolte) vale come vuota, e così una lettura che fallisce
     */
    default CompletableFuture<OptionalLong> estimatedRows(TableInfo table) {
        return CompletableFuture.completedFuture(OptionalLong.empty());
    }
}
