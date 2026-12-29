package deer.client.app.features;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * La struttura di una tabella come la vuole il progettista: colonne con la
 * chiave primaria segnata su ciascuna, indici, chiavi esterne e commento.
 * Indipendente dall'interfaccia e dal database.
 *
 * @param table la tabella
 * @param columns colonne in ordine
 * @param indexes indici, esclusa la chiave primaria
 * @param foreignKeys chiavi esterne
 * @param comment commento della tabella, vuoto se non c'è
 * @param primaryKeyName nome del vincolo di chiave primaria, vuoto se non si sa
 */
public record TableSpec(TableRef table, List<ColumnSpec> columns, List<IndexSpec> indexes,
        List<ForeignKeySpec> foreignKeys, String comment, String primaryKeyName) {

    /** Una struttura di cui non si conosce il nome della chiave primaria. */
    public TableSpec(TableRef table, List<ColumnSpec> columns, List<IndexSpec> indexes,
            List<ForeignKeySpec> foreignKeys, String comment) {
        this(table, columns, indexes, foreignKeys, comment, "");
    }

    /** Copia le liste e normalizza il commento. */
    public TableSpec {
        columns = List.copyOf(columns);
        indexes = List.copyOf(indexes);
        foreignKeys = List.copyOf(foreignKeys);
        comment = comment == null ? "" : comment;
        primaryKeyName = primaryKeyName == null ? "" : primaryKeyName;
    }

    /**
     * Le colonne della chiave primaria, nell'ordine della chiave ({@link ColumnSpec#keyPosition()}), che può
     * non essere quello delle colonne; quelle senza un posto vanno in coda, nell'ordine delle colonne.
     */
    public List<String> primaryKey() {
        return columns.stream().filter(ColumnSpec::primaryKey)
                .sorted(Comparator.comparingInt(c -> c.keyPosition() == 0 ? Integer.MAX_VALUE : c.keyPosition()))
                .map(ColumnSpec::name).toList();
    }

    /** La colonna con questo nome esatto, se c'è. */
    public Optional<ColumnSpec> column(String name) {
        return columns.stream().filter(c -> c.name().equals(name)).findFirst();
    }

    /** La stessa struttura per un'altra tabella. */
    public TableSpec withTable(TableRef ref) {
        return new TableSpec(ref, columns, indexes, foreignKeys, comment, primaryKeyName);
    }

    /** La stessa struttura con altre colonne. */
    public TableSpec withColumns(List<ColumnSpec> newColumns) {
        return new TableSpec(table, newColumns, indexes, foreignKeys, comment, primaryKeyName);
    }

    /** La stessa struttura con altri indici. */
    public TableSpec withIndexes(List<IndexSpec> newIndexes) {
        return new TableSpec(table, columns, newIndexes, foreignKeys, comment, primaryKeyName);
    }

    /** La stessa struttura con altre chiavi esterne. */
    public TableSpec withForeignKeys(List<ForeignKeySpec> newForeignKeys) {
        return new TableSpec(table, columns, indexes, newForeignKeys, comment, primaryKeyName);
    }

    /** La stessa struttura con un altro commento. */
    public TableSpec withComment(String newComment) {
        return new TableSpec(table, columns, indexes, foreignKeys, newComment, primaryKeyName);
    }

    /**
     * La struttura di una tabella esistente, letta dal catalogo. Ogni colonna
     * ricorda il suo nome originale; l'indice che implementa la chiave
     * primaria si tralascia, perché la chiave primaria è già sulle colonne.
     */
    public static TableSpec fromTableInfo(TableInfo info) {
        List<ColumnSpec> columns = new ArrayList<>();
        for (ColumnDef c : info.columns()) {
            columns.add(new ColumnSpec(c.name(), c.name(), c.typeName(), lengthOf(c), scaleOf(c), !c.nullable(),
                    c.defaultValue(), info.primaryKey().contains(c.name()), c.autoIncrement(), c.comment(),
                    c.generation(), c.generated(), info.primaryKey().indexOf(c.name()) + 1));
        }
        List<IndexSpec> indexes = new ArrayList<>();
        for (IndexDef i : info.indexes()) {
            if (!i.isPrimaryKey(info.primaryKey())) {
                indexes.add(IndexSpec.of(i));
            }
        }
        List<ForeignKeySpec> fks = new ArrayList<>();
        for (ForeignKeyDef fk : info.foreignKeys()) {
            fks.add(new ForeignKeySpec(fk.name(), fk.columns(), fk.refSchema(), fk.refTable(), fk.refColumns(),
                    fk.onUpdate(), fk.onDelete()));
        }
        return new TableSpec(TableRef.of(info.table()), columns, indexes, fks, info.comment(), info.primaryKeyName());
    }

    /** La lunghezza da mostrare: solo per i tipi che la prevedono e se è ragionevole. */
    static int lengthOf(ColumnDef c) {
        if (c.typeName().contains("(") || c.size() <= 0 || c.size() >= 1_000_000) {
            return 0;
        }
        return switch (c.jdbcType()) {
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR, Types.BINARY, Types.VARBINARY,
                    Types.DECIMAL, Types.NUMERIC -> c.size();
            default -> 0;
        };
    }

    static int scaleOf(ColumnDef c) {
        return lengthOf(c) > 0 && (c.jdbcType() == Types.DECIMAL || c.jdbcType() == Types.NUMERIC)
                ? Math.max(0, c.scale()) : 0;
    }
}
