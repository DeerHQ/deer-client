package deer.client.db;

import java.util.List;
import java.util.Optional;

/**
 * Tutto ciò che il catalogo dice di una tabella: colonne, chiave primaria,
 * chiavi esterne e indici. Per il diagramma ER gli indici possono mancare
 * (lista vuota), perché leggerli per ogni tabella costa troppo.
 *
 * @param table il nodo della tabella
 * @param columns colonne in ordine di posizione
 * @param primaryKey colonne della chiave primaria in ordine, vuota se non c'è
 * @param foreignKeys chiavi esterne
 * @param indexes indici, chiave primaria compresa se il database la descrive come indice
 * @param comment commento della tabella, vuoto se non c'è
 * @param binaryTextOrder vero se, nella sessione che esegue le query, il
 *        motore ordina il testo in modo binario, come il confronto {@code >}:
 *        lo dice un plugin che lo ha controllato su quella connessione
 *        ({@link DatabasePlugin#sessionTableInfo}, Oracle con
 *        {@code NLS_SORT} {@code BINARY}). Falso se non si sa
 * @param primaryKeyName nome del vincolo di chiave primaria, vuoto se non si sa
 */
public record TableInfo(MetaNode table, List<ColumnDef> columns, List<String> primaryKey,
        List<ForeignKeyDef> foreignKeys, List<IndexDef> indexes, String comment, boolean binaryTextOrder,
        String primaryKeyName) {

    /** Una tabella di cui non si conosce il nome della chiave primaria. */
    public TableInfo(MetaNode table, List<ColumnDef> columns, List<String> primaryKey,
            List<ForeignKeyDef> foreignKeys, List<IndexDef> indexes, String comment, boolean binaryTextOrder) {
        this(table, columns, primaryKey, foreignKeys, indexes, comment, binaryTextOrder, "");
    }

    /** Una tabella di cui non si sa come la sessione ordina il testo. */
    public TableInfo(MetaNode table, List<ColumnDef> columns, List<String> primaryKey,
            List<ForeignKeyDef> foreignKeys, List<IndexDef> indexes, String comment) {
        this(table, columns, primaryKey, foreignKeys, indexes, comment, false);
    }

    /** Copia le liste e normalizza il commento. */
    public TableInfo {
        columns = List.copyOf(columns);
        primaryKey = List.copyOf(primaryKey);
        foreignKeys = List.copyOf(foreignKeys);
        indexes = List.copyOf(indexes);
        comment = comment == null ? "" : comment;
        primaryKeyName = primaryKeyName == null ? "" : primaryKeyName;
    }

    /** La stessa tabella, con l'ordine del testo della sessione. */
    public TableInfo withBinaryTextOrder(boolean binary) {
        return new TableInfo(table, columns, primaryKey, foreignKeys, indexes, comment, binary, primaryKeyName);
    }

    /** La colonna con questo nome esatto, se c'è. */
    public Optional<ColumnDef> column(String name) {
        return columns.stream().filter(c -> c.name().equals(name)).findFirst();
    }
}
