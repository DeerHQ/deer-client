package deer.client.db.advisor;

import deer.client.db.MetaNode;
import java.util.List;

/**
 * Un indice che il server dice mancante, preso da un piano o dalle sue viste.
 *
 * @param table la tabella
 * @param equality le colonne confrontate per uguaglianza
 * @param inequality le colonne confrontate per intervallo
 * @param included le colonne solo da includere
 * @param uses quante volte sarebbe servito, {@code -1} se non si sa (dal piano)
 * @param impact il miglioramento stimato dal server, in percentuale
 */
public record MissingIndex(MetaNode table, List<String> equality, List<String> inequality, List<String> included,
        long uses, double impact) {
    /** Copia le liste. */
    public MissingIndex {
        equality = List.copyOf(equality);
        inequality = List.copyOf(inequality);
        included = List.copyOf(included);
    }

    /** Come si legge: colonne chiave e colonne incluse. */
    public String describe() {
        List<String> keys = new java.util.ArrayList<>(equality);
        keys.addAll(inequality);
        return "(" + String.join(", ", keys) + ")"
                + (included.isEmpty() ? "" : " INCLUDE (" + String.join(", ", included) + ")");
    }
}
