package deer.client.db.admin;

import deer.client.db.MetaNode;
import java.util.List;

/**
 * Un problema di un indice, trovato da {@link IndexAnalysis}.
 *
 * @param kind il tipo di problema
 * @param table la tabella
 * @param index l'indice da togliere, o il nome proposto per quello da creare
 * @param related l'indice che rende inutile {@code index}, o la chiave
 *     esterna senza indice; vuoto se non c'è
 * @param columns le colonne di {@code index}
 * @param condition la condizione di {@code index}, vuota se comprende tutte le righe
 * @param detail un dato in più: per un indice inutilizzato le letture e la dimensione
 * @param script l'istruzione proposta, da mostrare e non da eseguire da sola
 */
public record IndexFinding(Kind kind, MetaNode table, String index, String related, List<String> columns,
        String condition, String detail, String script) {

    /** I tipi di problema. */
    public enum Kind {
        /** Un indice uguale a un altro: stesse colonne nello stesso ordine, stessa condizione, stesse opzioni. */
        DUPLICATE,
        /** Un indice le cui colonne sono l'inizio di un altro indice, che può fare il suo lavoro. */
        OVERLAPPING,
        /** Una chiave esterna le cui colonne non sono l'inizio di nessun indice. */
        FOREIGN_KEY_WITHOUT_INDEX,
        /** Un indice che le statistiche del server non hanno mai visto usare. */
        UNUSED
    }

    /** Copia le colonne e normalizza i testi. */
    public IndexFinding {
        related = related == null ? "" : related;
        columns = columns == null ? List.of() : List.copyOf(columns);
        condition = condition == null ? "" : condition;
        detail = detail == null ? "" : detail;
    }
}
