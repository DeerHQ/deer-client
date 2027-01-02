package deer.client.db.plan;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Optional;

/** La lettura strutturata dei piani di un motore. */
public interface PlanReader {
    /**
     * Le radici del piano restituito dalle istruzioni di {@code explain}.
     *
     * @param labels i nomi delle colonne
     * @param rows le righe
     * @return vuoto se il risultato non è in una forma che questo lettore conosce
     */
    Optional<List<PlanNode>> read(List<String> labels, List<List<Object>> rows);

    /**
     * Legge un file di piano del motore.
     *
     * @param text il contenuto del file
     * @return le radici, vuoto se il file non è di questo motore
     * @throws IllegalArgumentException se è di questo motore ma non è valido
     */
    default Optional<List<PlanNode>> readFile(String text) {
        return Optional.empty();
    }

    /**
     * Perché il piano misurato non è riuscito, se è un permesso mancante.
     *
     * @param message il messaggio del server
     * @return quale permesso manca
     */
    default Optional<Explanation> failure(String message) {
        return Optional.empty();
    }
}
