package deer.client.db;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Un indice di una tabella.
 *
 * @param name nome dell'indice
 * @param unique vero se l'indice impone valori distinti
 * @param columns colonne, o espressioni, nell'ordine dell'indice, con il nome che hanno nel catalogo
 * @param detail ciò che l'indice ha in più; {@code null} se non si è potuto leggere, e allora non si può dire
 *     che è uguale a un altro
 * @param constraint vero se un vincolo della tabella o di un'altra si regge su questo indice, secondo il catalogo:
 *     il motore rifiuta di toglierlo con {@code DROP INDEX}
 * @param primaryKeyStatus se il catalogo identifica l'indice della chiave primaria
 */
public record IndexDef(String name, boolean unique, List<String> columns, IndexDetail detail, boolean constraint,
        PrimaryKeyStatus primaryKeyStatus) {

    /** Il ruolo dell'indice secondo il catalogo. */
    public enum PrimaryKeyStatus {
        UNKNOWN, PRIMARY, OTHER
    }

    /** Copia la lista delle colonne e normalizza il ruolo. */
    public IndexDef {
        columns = List.copyOf(columns);
        primaryKeyStatus = Objects.requireNonNullElse(primaryKeyStatus, PrimaryKeyStatus.UNKNOWN);
    }

    /** Un indice di cui il catalogo non dice se implementa la chiave primaria. */
    public IndexDef(String name, boolean unique, List<String> columns, IndexDetail detail, boolean constraint) {
        this(name, unique, columns, detail, constraint, PrimaryKeyStatus.UNKNOWN);
    }

    /** Un indice che nessun vincolo usa, per quanto se ne sa. */
    public IndexDef(String name, boolean unique, List<String> columns, IndexDetail detail) {
        this(name, unique, columns, detail, false);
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

    /** Vero per l'indice della chiave primaria. */
    public boolean isPrimaryKey(List<String> key) {
        return isPrimaryKey(key, false);
    }

    /** Se il ruolo è sconosciuto, confronta le colonne come fa il chiamante. */
    public boolean isPrimaryKey(List<String> key, boolean ignoreCase) {
        return switch (primaryKeyStatus) {
            case PRIMARY -> true;
            case OTHER -> false;
            case UNKNOWN -> uniqueEverywhere() && !key.isEmpty() && (ignoreCase
                    ? columns.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList()
                            .equals(key.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList())
                    : columns.equals(key));
        };
    }

    /** Le colonne da mostrare in un elenco: solo i nomi, o tutto l'indice se ha altro. */
    public String summary() {
        return detail == null || detail.plain() ? String.join(", ", columns) : description();
    }

    /** Lo stesso indice con un altro dettaglio. */
    public IndexDef withDetail(IndexDetail other) {
        return new IndexDef(name, unique, columns, other, constraint, primaryKeyStatus);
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
