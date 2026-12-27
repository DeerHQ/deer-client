package deer.client.engine;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.util.List;

/**
 * Le differenze tra due schemi, calcolate da {@link SchemaDiff#compare}: che
 * cosa manca, che cosa avanza e che cosa è diverso nello schema di
 * destinazione rispetto a quello di origine.
 *
 * @param added tabelle che ci sono nell'origine e non nella destinazione
 * @param removed tabelle che ci sono nella destinazione e non nell'origine
 * @param changed tabelle che ci sono in tutti e due, con qualche differenza
 */
public record SchemaDiffResult(List<TableInfo> added, List<TableInfo> removed, List<TableDiff> changed) {

    /** Copia le liste. */
    public SchemaDiffResult {
        added = List.copyOf(added);
        removed = List.copyOf(removed);
        changed = List.copyOf(changed);
    }

    /** Vero se i due schemi sono uguali. */
    public boolean isEmpty() {
        return added.isEmpty() && removed.isEmpty() && changed.isEmpty();
    }

    /**
     * Le differenze di una tabella presente nei due schemi. Le colonne, le
     * chiavi e gli indici «aggiunti» sono quelli dell'origine che mancano nella
     * destinazione; i «tolti» sono quelli della destinazione che l'origine non ha.
     *
     * @param source la tabella nell'origine
     * @param target la tabella nella destinazione
     * @param addedColumns colonne dell'origine che la destinazione non ha
     * @param removedColumns colonne della destinazione che l'origine non ha
     * @param changedColumns colonne con tipo, nullabilità o valore predefinito diversi
     * @param primaryKeyChanged vero se le colonne della chiave primaria sono diverse
     * @param addedForeignKeys chiavi esterne dell'origine che la destinazione non ha
     * @param removedForeignKeys chiavi esterne della destinazione che l'origine non ha
     * @param addedIndexes indici dell'origine che la destinazione non ha
     * @param removedIndexes indici della destinazione che l'origine non ha
     */
    public record TableDiff(TableInfo source, TableInfo target, List<ColumnDef> addedColumns,
            List<ColumnDef> removedColumns, List<ColumnChange> changedColumns, boolean primaryKeyChanged,
            List<ForeignKeyDef> addedForeignKeys, List<ForeignKeyDef> removedForeignKeys, List<IndexDef> addedIndexes,
            List<IndexDef> removedIndexes) {

        /** Copia le liste. */
        public TableDiff {
            addedColumns = List.copyOf(addedColumns);
            removedColumns = List.copyOf(removedColumns);
            changedColumns = List.copyOf(changedColumns);
            addedForeignKeys = List.copyOf(addedForeignKeys);
            removedForeignKeys = List.copyOf(removedForeignKeys);
            addedIndexes = List.copyOf(addedIndexes);
            removedIndexes = List.copyOf(removedIndexes);
        }

        /** Il nome della tabella, come lo scrive la destinazione. */
        public String name() {
            return target.table().name();
        }

        /** Vero se la tabella è uguale nei due schemi. */
        public boolean isEmpty() {
            return addedColumns.isEmpty() && removedColumns.isEmpty() && changedColumns.isEmpty()
                    && !primaryKeyChanged && addedForeignKeys.isEmpty() && removedForeignKeys.isEmpty()
                    && addedIndexes.isEmpty() && removedIndexes.isEmpty();
        }
    }

    /**
     * Una colonna presente nei due schemi con qualche differenza.
     *
     * @param source la colonna nell'origine, com'è da portare
     * @param target la colonna nella destinazione, com'è adesso
     * @param typeChanged vero se tipo, dimensione o scala sono diversi
     * @param nullableChanged vero se una accetta {@code NULL} e l'altra no
     * @param defaultChanged vero se il valore predefinito è diverso
     */
    public record ColumnChange(ColumnDef source, ColumnDef target, boolean typeChanged, boolean nullableChanged,
            boolean defaultChanged) {}
}
