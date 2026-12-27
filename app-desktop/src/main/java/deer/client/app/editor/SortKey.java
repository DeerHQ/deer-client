package deer.client.app.editor;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Una colonna dell'ordinamento scelto cliccando le intestazioni della
 * griglia: la prima è l'ordine principale, le altre (Maiusc+clic) i
 * secondari.
 *
 * @param column l'etichetta della colonna nel risultato
 * @param ascending vero per l'ordine crescente
 */
public record SortKey(String column, boolean ascending) {

    /**
     * Il testo di un {@code ORDER BY}, senza la parola chiave, con gli
     * identificatori quotati dal dialetto.
     *
     * @return vuoto se non c'è ordinamento
     */
    public static String orderBy(List<SortKey> keys, UnaryOperator<String> quoter) {
        return String.join(", ", keys.stream()
                .map(k -> quoter.apply(k.column()) + (k.ascending() ? "" : " DESC")).toList());
    }
}
