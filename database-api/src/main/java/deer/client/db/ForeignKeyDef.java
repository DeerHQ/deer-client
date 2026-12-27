package deer.client.db;

import java.util.List;

/**
 * Una chiave esterna, con le colonne di una chiave composta nell'ordine di
 * {@code KEY_SEQ}.
 *
 * @param name nome del vincolo, vuoto se il database non lo dà
 * @param columns colonne della tabella che punta
 * @param refSchema schema della tabella puntata, o {@code null} se è quello della tabella che punta;
 *     nei motori senza schemi, il catalogo puntato quando è un altro ({@link #target})
 * @param refTable tabella puntata
 * @param refColumns colonne puntate, nello stesso ordine di {@code columns}
 * @param onUpdate regola in aggiornamento: {@code NO ACTION}, {@code CASCADE},
 *     {@code SET NULL}, {@code SET DEFAULT} o {@code RESTRICT}
 * @param onDelete regola in cancellazione, con gli stessi valori
 */
public record ForeignKeyDef(String name, List<String> columns, String refSchema, String refTable,
        List<String> refColumns, String onUpdate, String onDelete) {

    /** Copia le liste e normalizza nome e regole. */
    public ForeignKeyDef {
        name = name == null ? "" : name;
        columns = List.copyOf(columns);
        refColumns = List.copyOf(refColumns);
        onUpdate = onUpdate == null ? "NO ACTION" : onUpdate;
        onDelete = onDelete == null ? "NO ACTION" : onDelete;
    }

    /** La tabella puntata, vista da {@code from}, la tabella che ha la chiave. */
    public MetaNode target(MetaNode from) {
        return from.otherTable(refSchema, refTable);
    }
}
