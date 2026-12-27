package deer.client.db;

import java.util.List;

/**
 * Un indice di una tabella.
 *
 * @param name nome dell'indice
 * @param unique vero se l'indice impone valori distinti
 * @param columns colonne, o espressioni, nell'ordine dell'indice, con il nome che hanno nel catalogo
 * @param detail ciò che l'indice ha in più; {@code null} se non si è potuto leggere, e allora non si può dire
 *     che è uguale a un altro
 */
public record IndexDef(String name, boolean unique, List<String> columns, IndexDetail detail) {

    /** Copia la lista delle colonne. */
    public IndexDef {
        columns = List.copyOf(columns);
    }

    /** Un indice di cui si conoscono solo nome, unicità e colonne. */
    public IndexDef(String name, boolean unique, List<String> columns) {
        this(name, unique, columns, null);
    }

    /** La condizione delle righe comprese nell'indice; vuota se le comprende tutte o se non si sa. */
    public String predicate() {
        return detail == null ? "" : detail.predicate();
    }

    /** Vero se impone valori distinti su tutta la tabella: un indice unico con una condizione non lo fa. */
    public boolean uniqueEverywhere() {
        return unique && predicate().isEmpty();
    }

    /** Le colonne da mostrare in un elenco: solo i nomi, o tutto l'indice se ha altro. */
    public String summary() {
        return detail == null || detail.plain() ? String.join(", ", columns) : description();
    }

    /** Lo stesso indice con un altro dettaglio. */
    public IndexDef withDetail(IndexDetail other) {
        return new IndexDef(name, unique, columns, other);
    }

    /** Come si legge: le colonne, o la forma scritta dal server, e la condizione se c'è. */
    public String description() {
        String list = "(" + String.join(", ", columns) + ")";
        if (detail == null) {
            return list;
        }
        return (detail.kind().isEmpty() ? "" : detail.kind() + " ")
                + (detail.body().isEmpty() ? list : detail.body())
                + (detail.predicate().isEmpty() ? "" : " WHERE " + detail.predicate());
    }
}
