package deer.client.analysis.model;

import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.LogicalType;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Il modello logico nel dialetto di un motore: le tabelle con i tipi veri
 * ({@link DatabasePlugin#columnTypeOf}), il DDL che le crea nell'ordine
 * giusto e, per il confronto con un database, le tabelle lette dal catalogo
 * riportate agli stessi tipi. Non conosce nessun motore: tutto ciò che
 * cambia da un database all'altro lo dice il plugin.
 *
 * <p>Gli attributi della chiave primaria sono obbligatori, salvo quelli importati
 * senza {@code NOT NULL} dove il motore lo ammette. Un vincolo di unicità diventa
 * un indice unico; una relazione {@code 1:1}
 * aggiunge un indice unico sulla chiave esterna se non c'è già; una relazione
 * {@code N:M} diventa una tabella di collegamento con le chiavi primarie delle
 * due entità.
 */
public final class ModelSchema {
    private ModelSchema() {}

    /**
     * Le tabelle del modello per il motore del plugin: le entità e le tabelle
     * di collegamento delle relazioni {@code N:M}.
     *
     * @param catalog il catalogo delle tabelle, o {@code null}
     * @param schema lo schema delle tabelle, o {@code null}
     * @throws IllegalArgumentException se il modello ha errori ({@link ModelCheck})
     */
    public static List<TableInfo> tables(DataModel model, DatabasePlugin plugin, String catalog, String schema) {
        List<Explanation> problems = ModelCheck.issues(model);
        if (!problems.isEmpty()) {
            throw new ExplainedArgumentException(ModelProblem.lines(problems));
        }
        String sc = blankToNull(schema);
        String cat = blankToNull(catalog);
        List<TableInfo> out = new ArrayList<>();
        for (Entity e : model.entities()) {
            out.add(entityTable(model, e, plugin, cat, sc));
        }
        for (Relationship r : model.relationships()) {
            if (r.cardinality() == Cardinality.MANY_TO_MANY) {
                out.add(junctionTable(model, r, plugin, cat, sc));
            }
        }
        return out;
    }

    private static TableInfo entityTable(DataModel model, Entity e, DatabasePlugin plugin, String catalog,
            String schema) {
        List<ColumnDef> columns = new ArrayList<>();
        for (int i = 0; i < e.attributes().size(); i++) {
            Attribute a = e.attributes().get(i);
            boolean nullableKey = a.nullablePrimaryKey() && plugin.nullablePrimaryKeys();
            boolean required = a.required() || e.inPrimaryKey(a.name()) && !nullableKey;
            DataModel.Generation generation = a.generation();
            if (generation != null && (!plugin.modelsColumnGeneration() || !generation.driverId().equals(plugin.id()))) {
                throw new ExplainedArgumentException(
                        Explanation.of(ModelProblem.GENERATION_OTHER_ENGINE, e.name(), a.name(), plugin.displayName()));
            }
            columns.add(new ColumnDef(a.name(), plugin.columnTypeOf(a.logicalType()), Types.OTHER, 0, 0, !required,
                    a.defaultValue().isEmpty() ? null : a.defaultValue(), generation != null && generation.autoIncrement(),
                    a.comment(), i + 1, generation != null && generation.computed(),
                    generation == null ? "" : generation.clause()));
        }
        List<String> pk = e.primaryKey().stream().map(p -> attributeName(e, p)).toList();
        List<ForeignKeyDef> fks = new ArrayList<>();
        List<IndexDef> indexes = new ArrayList<>();
        for (DataModel.Unique u : e.uniques()) {
            indexes.add(new IndexDef(u.name(), true, u.columns().stream().map(c -> attributeName(e, c)).toList()));
        }
        for (DataModel.Index i : e.indexes()) {
            indexes.add(new IndexDef(i.name(), i.unique(), i.columns().stream().map(c -> attributeName(e, c))
                    .toList()));
        }
        for (Relationship r : model.relationships()) {
            if (r.cardinality() == Cardinality.MANY_TO_MANY || !r.from().equalsIgnoreCase(e.name())) {
                continue;
            }
            Entity parent = model.entity(r.to()).orElseThrow();
            List<String> cols = r.fromAttributes().stream().map(c -> attributeName(e, c)).toList();
            fks.add(new ForeignKeyDef(r.name(), cols, schema, parent.name(),
                    r.toAttributes().stream().map(c -> attributeName(parent, c)).toList(), r.onUpdate(),
                    r.onDelete()));
            if (r.cardinality() == Cardinality.ONE_TO_ONE && !uniqueOn(lower(cols), lower(pk), indexes)) {
                indexes.add(new IndexDef(r.name() + "_uq", true, cols));
            }
        }
        return new TableInfo(node(e.name(), catalog, schema), columns, pk, fks, indexes, e.comment());
    }

    private static boolean uniqueOn(List<String> columns, List<String> pk, List<IndexDef> indexes) {
        Set<String> wanted = new HashSet<>(columns);
        if (new HashSet<>(pk).equals(wanted)) {
            return true;
        }
        return indexes.stream().anyMatch(i -> i.unique() && new HashSet<>(lower(i.columns())).equals(wanted));
    }

    /**
     * La tabella di collegamento di una {@code N:M}: per ogni attributo della
     * chiave primaria di ciascuna entità una colonna {@code entità_attributo},
     * dello stesso tipo; la chiave primaria è l'insieme delle colonne e le due
     * chiavi esterne seguono la regola in cancellazione della relazione.
     */
    private static TableInfo junctionTable(DataModel model, Relationship r, DatabasePlugin plugin, String catalog,
            String schema) {
        Entity a = model.entity(r.from()).orElseThrow();
        Entity b = model.entity(r.to()).orElseThrow();
        List<ColumnDef> columns = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<String> aCols = junctionColumns(a, plugin, columns, used);
        List<String> bCols = junctionColumns(b, plugin, columns, used);
        List<String> pk = new ArrayList<>(aCols);
        pk.addAll(bCols);
        String table = r.junctionTable();
        String fkB = "fk_" + table + "_" + b.name() + (a.name().equalsIgnoreCase(b.name()) ? "_2" : "");
        List<ForeignKeyDef> fks = List.of(
                new ForeignKeyDef("fk_" + table + "_" + a.name(), aCols, schema, a.name(),
                        a.primaryKey().stream().map(p -> attributeName(a, p)).toList(), r.onUpdate(), r.onDelete()),
                new ForeignKeyDef(fkB, bCols, schema, b.name(),
                        b.primaryKey().stream().map(p -> attributeName(b, p)).toList(), r.onUpdate(), r.onDelete()));
        return new TableInfo(node(table, catalog, schema), columns, pk, fks, List.of(), "");
    }

    private static List<String> junctionColumns(Entity e, DatabasePlugin plugin, List<ColumnDef> columns,
            Set<String> used) {
        List<String> out = new ArrayList<>();
        for (String p : e.primaryKey()) {
            Attribute attr = e.attribute(p).orElseThrow();
            String base = lower(e.name()) + "_" + attr.name();
            String name = base;
            for (int n = 2; !used.add(lower(name)); n++) {
                name = base + "_" + n;
            }
            columns.add(new ColumnDef(name, plugin.columnTypeOf(attr.logicalType()), Types.OTHER, 0, 0, false, null,
                    false, "", columns.size() + 1));
            out.add(name);
        }
        return out;
    }

    /**
     * Il DDL che crea il modello da zero, nel dialetto del plugin: un
     * {@code CREATE TABLE} per tabella con le sue chiavi esterne, i padri
     * prima dei figli, poi indici e commenti. Le chiavi esterne di un ciclo
     * restano nel {@code CREATE TABLE} se il motore accetta riferimenti a
     * tabelle ancora da creare. Negli altri casi si aggiungono dopo con
     * {@code ALTER TABLE}, dove il motore lo permette. Ciò che il motore
     * non sa rappresentare ({@link #limits}) è indicato nei commenti.
     */
    public static String ddl(DataModel model, DatabasePlugin plugin, String catalog, String schema) {
        List<TableInfo> tables = tables(model, plugin, catalog, schema);
        StringBuilder out = new StringBuilder();
        out.append(SqlComment.of(ModelNote.HEADER, model.name().isEmpty() ? ModelNote.UNNAMED : model.name(),
                plugin.displayName())).append('\n');
        plugin.createTableCaveat().ifPresent(c -> out.append(SqlComment.of(c)).append('\n'));
        typeLimits(model, plugin).forEach(limit -> out.append(SqlComment.of(limit)).append('\n'));
        out.append(createScript(tables, plugin));
        return out.toString();
    }

    /**
     * Le parti del modello che il motore non sa rappresentare, tabella per tabella: da mostrare prima di
     * proporre l'esecuzione, perché senza quei vincoli il database accetta dati che il modello vieta.
     */
    public static List<Explanation> limits(DataModel model, DatabasePlugin plugin) {
        List<TableInfo> tables = tables(model, plugin, null, null);
        List<Explanation> limits = new ArrayList<>(typeLimits(model, plugin));
        tables.forEach(table -> limits.addAll(plugin.unsupportedIn(table)));
        return List.copyOf(limits);
    }

    /** I limiti dei tipi del modello che il motore perde, anche se le tabelle sono già allineate. */
    public static List<Explanation> typeLimits(DataModel model, DatabasePlugin plugin) {
        List<Explanation> limits = new ArrayList<>();
        for (Entity entity : model.entities()) {
            for (Attribute attribute : entity.attributes()) {
                plugin.modelTypeLimit(attribute.logicalType(), entity.name(), attribute.name()).ifPresent(limits::add);
            }
        }
        return List.copyOf(limits);
    }

    /**
     * Le parti del modello che il motore rifiuta, tabella per tabella: con una di queste lo script si fermerebbe a
     * metà, quindi si cambia il modello prima di eseguirlo.
     */
    public static List<Explanation> rejected(DataModel model, DatabasePlugin plugin) {
        return rejected(tables(model, plugin, null, null), plugin);
    }

    /** Come {@link #rejected(DataModel, DatabasePlugin)}, per le tabelle date. */
    public static List<Explanation> rejected(List<TableInfo> tables, DatabasePlugin plugin) {
        return tables.stream().flatMap(t -> plugin.rejectedIn(t).stream()).toList();
    }

    /**
     * Lo script che crea le tabelle date, nell'ordine delle chiavi esterne;
     * le chiavi verso tabelle che non sono nell'elenco restano nel
     * {@code CREATE TABLE} così come sono.
     */
    public static String createScript(List<TableInfo> tables, DatabasePlugin plugin) {
        Map<String, TableInfo> byName = new LinkedHashMap<>();
        for (TableInfo t : tables) {
            byName.put(lower(t.table().name()), t);
        }
        List<TableInfo> ordered = new ArrayList<>();
        Set<String> created = new HashSet<>();
        List<TableInfo> pending = new ArrayList<>(tables);
        while (!pending.isEmpty()) {
            TableInfo next = pending.stream().filter(t -> t.foreignKeys().stream().allMatch(fk -> {
                String ref = lower(fk.refTable());
                return created.contains(ref) || !byName.containsKey(ref) || ref.equals(lower(t.table().name()));
            })).findFirst().orElse(pending.getFirst());
            pending.remove(next);
            ordered.add(next);
            created.add(lower(next.table().name()));
        }
        StringBuilder out = new StringBuilder();
        List<String> later = new ArrayList<>();
        Set<String> done = new HashSet<>();
        boolean referencesMissingTables = plugin.referencesMissingTables();
        for (TableInfo t : ordered) {
            String self = lower(t.table().name());
            List<ForeignKeyDef> now = new ArrayList<>();
            for (ForeignKeyDef fk : t.foreignKeys()) {
                String ref = lower(fk.refTable());
                if (referencesMissingTables || !byName.containsKey(ref) || done.contains(ref) || ref.equals(self)) {
                    now.add(fk);
                } else {
                    later.add(plugin.addForeignKeySql(t.table(), fk));
                }
            }
            TableInfo create = new TableInfo(t.table(), t.columns(), t.primaryKey(), now, t.indexes(), t.comment());
            if (!out.isEmpty()) {
                out.append('\n');
            }
            out.append(plugin.createTableSql(create).strip()).append('\n');
            done.add(self);
        }
        if (!later.isEmpty()) {
            out.append('\n').append(String.join("\n", later)).append('\n');
        }
        return out.toString();
    }

    /**
     * Le tabelle lette dal catalogo, riportate al linguaggio del modello per
     * confrontarle con {@link #tables}: una colonna con lo stesso tipo
     * astratto della colonna del modello (o con lo stesso tipo scritto) prende
     * il tipo del modello, le altre il tipo del plugin per il loro tipo
     * astratto; una chiave esterna senza nome, o con un nome diverso ma la
     * stessa struttura, prende il nome della relazione del modello. Un
     * predefinito che il motore ha solo riscritto prende il testo del modello
     * ({@link DatabasePlugin#sameDefault}). Si confronta la generazione dichiarata dal modello
     * e si ignorano gli indici che il modello non sa descrivere. Un indice non univoco a servizio
     * di un vincolo conta solo se il modello lo dichiara come indice.
     *
     * @param database le tabelle lette dal database, con gli indici
     * @param model le tabelle del modello per lo stesso plugin
     */
    public static List<TableInfo> alignForCompare(List<TableInfo> database, List<TableInfo> model,
            DatabasePlugin plugin) {
        Map<String, TableInfo> wanted = new LinkedHashMap<>();
        for (TableInfo t : model) {
            wanted.put(lower(t.table().name()), t);
        }
        List<TableInfo> out = new ArrayList<>();
        for (TableInfo db : database) {
            TableInfo m = wanted.get(lower(db.table().name()));
            List<ColumnDef> columns = new ArrayList<>();
            for (ColumnDef c : db.columns()) {
                ColumnDef mc = m == null ? null : m.columns().stream()
                        .filter(x -> x.name().equalsIgnoreCase(c.name())).findFirst().orElse(null);
                boolean generation = mc != null && !mc.generation().isEmpty();
                String defaultValue = generation && !c.generation().isEmpty() ? null
                        : mc != null && plugin.sameDefault(c, mc.defaultValue()) ? mc.defaultValue() : c.defaultValue();
                columns.add(new ColumnDef(c.name(), alignedType(c, mc, plugin), Types.OTHER, 0, 0, c.nullable(),
                        defaultValue, generation && c.autoIncrement(), c.comment(), c.ordinal(),
                        generation && c.generated(), generation ? c.generation() : ""));
            }
            List<ForeignKeyDef> fks = db.foreignKeys().stream().map(fk -> m == null ? fk : alignedKey(fk, m))
                    .toList();
            out.add(new TableInfo(db.table(), columns, db.primaryKey(), fks, db.indexes().stream()
                    .filter(i -> describes(db, i))
                    .filter(i -> !i.constraint() || i.unique() || declaresIndex(m, i.name()))
                    .map(i -> i.withDetail(null)).toList(), db.comment()));
        }
        return out;
    }

    private static boolean declaresIndex(TableInfo model, String name) {
        return model != null && model.indexes().stream().anyMatch(i -> i.name().equalsIgnoreCase(name));
    }

    /**
     * Vero se il modello può descrivere l'indice senza cambiare ciò che
     * impone: solo attributi, tutte le righe e, se è unico, niente altro. Di
     * un indice non unico può tralasciare l'ordine delle colonne.
     */
    static boolean describes(TableInfo table, IndexDef index) {
        return index.predicate().isEmpty() && index.columns().stream().allMatch(c -> table.column(c).isPresent())
                && (!index.unique() || index.detail() == null || index.detail().plain());
    }

    private static String alignedType(ColumnDef db, ColumnDef model, DatabasePlugin plugin) {
        String written = DdlWriter.typeOf(db);
        Optional<String> logical = plugin.logicalTypeOf(db).map(plugin::columnTypeOf);
        if (model != null && (squash(written).equals(squash(model.typeName()))
                || logical.map(t -> squash(t).equals(squash(model.typeName()))).orElse(false))) {
            return model.typeName();
        }
        return logical.orElse(written);
    }

    private static ForeignKeyDef alignedKey(ForeignKeyDef fk, TableInfo model) {
        for (ForeignKeyDef m : model.foreignKeys()) {
            if (lower(m.columns()).equals(lower(fk.columns())) && lower(m.refTable()).equals(lower(fk.refTable()))
                    && lower(m.refColumns()).equals(lower(fk.refColumns()))) {
                return new ForeignKeyDef(m.name(), fk.columns(), fk.refSchema(), fk.refTable(), fk.refColumns(),
                        fk.onUpdate(), fk.onDelete());
            }
        }
        return fk;
    }

    /**
     * Il tipo astratto di una colonna del catalogo come lo vede il plugin, o
     * un testo senza limite se il modello non ha un tipo corrispondente.
     */
    public static LogicalType logicalOrText(DatabasePlugin plugin, ColumnDef column) {
        return plugin.logicalTypeOf(column).orElse(LogicalType.text(0));
    }

    private static String attributeName(Entity e, String name) {
        return e.attribute(name).map(Attribute::name).orElse(name);
    }

    static MetaNode node(String table, String catalog, String schema) {
        return new MetaNode(MetaKind.TABLE, table, catalog, schema, null, null, "", false);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String squash(String type) {
        return type.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    static List<String> lower(List<String> list) {
        return list.stream().map(ModelSchema::lower).toList();
    }
}
