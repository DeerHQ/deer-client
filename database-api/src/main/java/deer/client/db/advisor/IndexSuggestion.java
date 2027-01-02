package deer.client.db.advisor;

import deer.client.db.MetaNode;
import java.util.List;

/**
 * Un indice che riunisce uno o più suggerimenti del server.
 *
 * @param table la tabella
 * @param keys le colonne chiave, in ordine
 * @param included le colonne incluse
 * @param covers i suggerimenti che copre
 * @param uses quante volte sarebbero serviti in tutto, {@code -1} se non si sa
 * @param impact il miglioramento stimato più alto
 * @param coveredBy un indice esistente che li copre già, vuoto se non c'è
 * @param extended un indice esistente che basta estendere, vuoto se non c'è
 * @param script l'istruzione proposta, da mostrare e mai da eseguire da sola; vuota se non serve
 */
public record IndexSuggestion(MetaNode table, List<String> keys, List<String> included, List<MissingIndex> covers,
        long uses, double impact, String coveredBy, String extended, String script) {
    /** Copia le liste. */
    public IndexSuggestion {
        keys = List.copyOf(keys);
        included = List.copyOf(included);
        covers = List.copyOf(covers);
    }
}
