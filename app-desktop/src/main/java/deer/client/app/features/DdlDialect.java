package deer.client.app.features;

import java.util.Collection;
import java.util.List;

/**
 * Come si scrive il DDL in un dialetto SQL. Il progettista di tabelle e il
 * confronto di schemi lo usano per generare gli script; ogni metodo
 * restituisce le istruzioni senza il punto e virgola finale (lo aggiunge
 * {@link DdlScript}). Una riga che comincia con {@code --} è un commento,
 * per un'operazione che il dialetto non sa scrivere.
 *
 * <p>{@link GenericDdlDialect} è l'implementazione in SQL standard; un motore
 * può fornirne una sua.
 */
public interface DdlDialect {

    /** L'identificatore tra virgolette, se servono. */
    String quote(String identifier);

    /** Il nome della tabella qualificato con lo schema, se c'è. */
    default String qualified(TableRef table) {
        String name = quote(table.name());
        return table.schema() == null || table.schema().isEmpty() ? name : quote(table.schema()) + "." + name;
    }

    /** Il tipo della colonna, con lunghezza e scala. */
    default String columnType(ColumnSpec column) {
        return column.fullType();
    }

    /** {@code CREATE TABLE} con colonne, chiavi e vincoli, seguito da indici e commenti. */
    List<String> createTable(TableSpec table);

    /** {@code DROP TABLE}. */
    List<String> dropTable(TableRef table);

    /** Vero se {@code DROP TABLE} può applicare alle tabelle collegate le azioni {@code ON DELETE}. */
    default boolean dropTableAppliesDeleteActions() {
        return false;
    }

    /** Rinomina la tabella, nello stesso schema. */
    List<String> renameTable(TableRef table, String newName);

    /** Aggiunge una colonna, senza chiave primaria né commento. */
    List<String> addColumn(TableRef table, ColumnSpec column);

    /** Toglie una colonna. */
    List<String> dropColumn(TableRef table, String column);

    /**
     * Cambia tipo, {@code NOT NULL}, valore predefinito e generazione di una
     * colonna. Il nome di {@code after} è quello attuale (le rinomine sono già
     * state fatte); i commenti si cambiano con {@link #columnComment}.
     */
    List<String> alterColumn(TableRef table, ColumnSpec before, ColumnSpec after);

    /** Rinomina una colonna. */
    List<String> renameColumn(TableRef table, String oldName, String newName);

    /** Aggiunge la chiave primaria. */
    List<String> addPrimaryKey(TableRef table, List<String> columns);

    /** Toglie la chiave primaria. */
    List<String> dropPrimaryKey(TableRef table);

    /** Toglie la chiave primaria con il nome del vincolo, se noto. */
    default List<String> dropPrimaryKey(TableRef table, String constraintName) {
        return dropPrimaryKey(table);
    }

    /**
     * Vero se le istruzioni fanno generare al database il valore di {@code after}, o smettere di farlo, come dice
     * {@link ColumnSpec#autoIncrement()}.
     *
     * @param before la colonna com'è, o {@code null} se è nuova
     * @param onlyKey vero se la colonna è da sola la chiave primaria di una tabella nuova
     */
    default boolean writesAutoIncrement(ColumnSpec before, ColumnSpec after, boolean onlyKey) {
        return true;
    }

    /** Vero se le istruzioni scrivono la formula di questa colonna calcolata ({@link ColumnSpec#generated()}). */
    default boolean writesComputed(ColumnSpec column) {
        return false;
    }

    /**
     * Vero se {@link #alterColumn} non basta e la colonna va tolta e rifatta, come per diventare calcolata.
     *
     * @param retyped i nomi delle colonne della tabella che cambiano tipo
     */
    default boolean recreatesColumn(ColumnSpec before, ColumnSpec after, Collection<String> retyped) {
        return false;
    }

    /** Vero se {@link #createIndex} può scrivere l'indice com'è; altrimenti risponde con un commento. */
    default boolean canCreateIndex(IndexSpec index) {
        return index.detail() == null;
    }

    /** {@code CREATE [UNIQUE] INDEX}. */
    List<String> createIndex(TableRef table, IndexSpec index);

    /** {@code DROP INDEX}. */
    List<String> dropIndex(TableRef table, IndexSpec index);

    /** Falso se una chiave esterna si dichiara solo creando la tabella ({@link #createTable}). */
    default boolean altersForeignKeys() {
        return true;
    }

    /** Vero se la creazione non controlla la tabella puntata: può non esserci ancora, o non avere la chiave. */
    default boolean referencesMissingTables() {
        return false;
    }

    /** Vero se una chiave esterna può puntare a una tabella di un altro schema. */
    default boolean qualifiesReferences() {
        return true;
    }

    /** I commenti che spiegano perché il motore rifiuta questa chiave anche nella creazione; vuoto se la accetta. */
    default List<String> rejectedForeignKey(TableRef table, ForeignKeySpec foreignKey) {
        return List.of();
    }

    /** Aggiunge una chiave esterna. */
    List<String> addForeignKey(TableRef table, ForeignKeySpec foreignKey);

    /** Toglie una chiave esterna. */
    List<String> dropForeignKey(TableRef table, ForeignKeySpec foreignKey);

    /** Il commento della tabella; vuoto per toglierlo. */
    List<String> tableComment(TableRef table, String comment);

    /** Il commento di una colonna; vuoto per toglierlo. */
    List<String> columnComment(TableRef table, String column, String comment);
}
