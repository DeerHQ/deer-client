package deer.client.app.objects;

import deer.client.app.grid.ReferenceQueries;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Le chiavi dei dizionari già chieste al database, colonna per colonna, e
 * fino a quale riga caricata si è guardato. Quando arriva una pagina in
 * fondo si guardano solo le sue righe ({@link #startFor}), e di quelle si
 * chiedono solo le chiavi mai viste ({@link #fresh}): rileggere a ogni
 * pagina i valori di tutte le righe caricate costava in proporzione a
 * quante erano.
 */
final class DictionaryKeys {
    private final Map<Integer, Set<String>> looked = new HashMap<>();
    private List<Integer> columns = List.of();
    private int rows;

    /** Dimentica tutto: colonne o dizionari sono cambiati, le chiavi si chiedono di nuovo. */
    void clear() {
        looked.clear();
        columns = List.of();
        rows = 0;
    }

    /**
     * Da quale riga caricata guardare. È {@code from} solo se le righe prima
     * di quella sono già state guardate tutte, e proprio per queste colonne;
     * altrimenti 0, e si guardano tutte.
     *
     * @param from la posizione della prima riga nuova; 0 se non è una pagina in fondo
     * @param active le colonne con un dizionario acceso
     * @param loaded quante righe sono caricate adesso
     */
    int startFor(int from, List<Integer> active, int loaded) {
        int start = from > 0 && from == rows && from <= loaded && active.equals(columns)
                && looked.keySet().containsAll(active) ? from : 0;
        columns = List.copyOf(active);
        rows = loaded;
        return start;
    }

    /**
     * Tra i valori distinti di una colonna, quelli mai chiesti: da ora
     * risultano chiesti.
     *
     * @param column la colonna
     * @param distinct i valori, come chiavi a una colonna
     */
    List<Object> fresh(int column, Collection<List<Object>> distinct) {
        Set<String> seen = looked.computeIfAbsent(column, k -> new HashSet<>());
        List<Object> out = new ArrayList<>();
        for (List<Object> k : distinct) {
            if (seen.add(ReferenceQueries.keyText(k.getFirst()))) {
                out.add(k.getFirst());
            }
        }
        return out;
    }
}
