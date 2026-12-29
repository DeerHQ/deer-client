package deer.client.analysis.model;

import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.LogicalType;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Il cammino inverso: un modello logico da uno schema che esiste. Le tabelle
 * diventano entità, le colonne attributi col tipo astratto che dice il
 * plugin ({@link DatabasePlugin#logicalTypeOf}), gli indici unici vincoli di
 * unicità, le chiavi esterne relazioni ({@code 1:1} se le colonne della
 * chiave sono anche uniche). Le viste non entrano nel modello.
 */
public final class ModelReverse {
    private ModelReverse() {}

    /** Il modello ignora le maiuscole nei nomi delle entità. Per schemi e cataloghi conta il nome esatto. */
    private record TableKey(String catalog, String schema, String name) {
        TableKey(MetaNode table) {
            this(Objects.toString(table.catalog(), ""), Objects.toString(table.schema(), ""),
                    ModelSchema.lower(table.name()));
        }
    }

    /**
     * Il modello e ciò che non è stato possibile riportare.
     *
     * @param model il modello
     * @param notes ciò che non entra nel modello, per esempio tipi non rappresentabili e chiavi verso tabelle
     *     fuori dallo schema
     */
    public record Result(DataModel model, List<Explanation> notes) {
        /** Copia la lista. */
        public Result {
            notes = List.copyOf(notes);
        }

        /** Le note in italiano. */
        public List<String> warnings() {
            return notes.stream().map(Explanation::message).toList();
        }
    }

    /**
     * Il modello delle tabelle lette dal catalogo, meglio se con gli indici
     * ({@link DatabasePlugin#tableInfo}).
     *
     * @param name il nome del modello
     */
    public static Result fromTables(String name, List<TableInfo> tables, DatabasePlugin plugin) {
        List<TableInfo> real = tables.stream().filter(t -> t.table().kind() == MetaKind.TABLE).toList();
        Map<TableKey, String> names = new HashMap<>();
        real.forEach(t -> names.putIfAbsent(new TableKey(t.table()), t.table().name()));
        List<Explanation> notes = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        List<Relationship> relationships = new ArrayList<>();
        Set<String> relationshipNames = new HashSet<>();
        for (TableInfo t : real) {
            String table = t.table().name();
            List<String> pk = ModelSchema.lower(t.primaryKey());
            List<Attribute> attributes = new ArrayList<>();
            for (ColumnDef c : t.columns()) {
                LogicalType type = plugin.logicalTypeOf(c).orElseGet(() -> {
                    notes.add(Explanation.of(ModelProblem.NO_ABSTRACT_TYPE, table, c.name(), c.typeName()));
                    return LogicalType.text(0);
                });
                boolean nullableKey = c.nullable() && plugin.nullablePrimaryKeys()
                        && pk.contains(ModelSchema.lower(c.name()));
                DataModel.Generation generation = plugin.modelsColumnGeneration() && !c.generation().isEmpty()
                        ? new DataModel.Generation(plugin.id(), c.generation(), c.autoIncrement(), c.generated()) : null;
                boolean missingGeneration = plugin.modelsColumnGeneration() && generation == null
                        && (c.autoIncrement() || c.generated());
                if (missingGeneration) {
                    notes.add(Explanation.of(ModelProblem.GENERATION_UNAVAILABLE, table, c.name()));
                }
                attributes.add(new Attribute(c.name(), type.toString(), !c.nullable(),
                        generation != null || missingGeneration ? null : c.defaultValue(), c.comment(), nullableKey,
                        generation));
            }
            List<DataModel.Unique> uniques = new ArrayList<>();
            List<DataModel.Index> indexes = new ArrayList<>();
            for (IndexDef i : t.indexes()) {
                if (i.uniqueEverywhere() && ModelSchema.lower(i.columns()).equals(pk)) {
                    continue;
                }
                if (!ModelSchema.describes(t, i)) {
                    notes.add(Explanation.of(ModelProblem.INDEX_OUTSIDE, i.name(), table, i.description()));
                    continue;
                }
                if (i.unique()) {
                    uniques.add(new DataModel.Unique(i.name(), i.columns()));
                } else {
                    indexes.add(new DataModel.Index(i.name(), false, i.columns()));
                }
            }
            entities.add(new Entity(table, t.comment(), null, null, attributes, t.primaryKey(), uniques, indexes));
            for (ForeignKeyDef fk : t.foreignKeys()) {
                String to = names.get(new TableKey(fk.target(t.table())));
                if (to == null) {
                    String ref = fk.refSchema();
                    String target = ref == null || ref.isEmpty() ? fk.refTable() : ref + "." + fk.refTable();
                    notes.add(Explanation.of(ModelProblem.FOREIGN_KEY_OUTSIDE, table, target));
                    continue;
                }
                String relName = fk.name().isEmpty() ? "fk_" + table + "_" + fk.refTable() : fk.name();
                String unique = relName;
                for (int n = 2; !relationshipNames.add(ModelSchema.lower(unique)); n++) {
                    unique = relName + "_" + n;
                }
                Set<String> cols = new HashSet<>(ModelSchema.lower(fk.columns()));
                boolean oneToOne = cols.equals(new HashSet<>(pk)) || t.indexes().stream()
                        .anyMatch(i -> i.uniqueEverywhere() && new HashSet<>(ModelSchema.lower(i.columns())).equals(cols));
                relationships.add(new Relationship(unique, table, fk.columns(), to, fk.refColumns(),
                        oneToOne ? Cardinality.ONE_TO_ONE : Cardinality.ONE_TO_MANY, fk.onDelete(), fk.onUpdate(),
                        null));
            }
        }
        return new Result(new DataModel(DataModel.FORMAT, name, entities, relationships, List.of()), notes);
    }
}
