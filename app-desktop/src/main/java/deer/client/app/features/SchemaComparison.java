package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.SqlComment;
import deer.client.db.SqlNames;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Il confronto di due schemi letti dal catalogo, senza interfaccia. La
 * sorgente è lo schema come si vuole; la destinazione è quello da portare
 * alla sorgente. Una tabella «aggiunta» c'è solo nella sorgente (lo script la
 * crea), una «tolta» c'è solo nella destinazione (lo script la toglie).
 */
public final class SchemaComparison {
    private SchemaComparison() {}

    /** Il tipo di una differenza. */
    public enum Change {
        /** Solo nella sorgente. */
        ADDED,
        /** Solo nella destinazione. */
        REMOVED,
        /** In entrambe, ma diverso. */
        CHANGED,
        /** Uguale. */
        SAME
    }

    /** Di che cosa è una differenza dentro una tabella. */
    public enum ItemType {
        COLUMN, PRIMARY_KEY, INDEX, FOREIGN_KEY, COMMENT,
        /** Una proprietà della tabella che lo script non scrive ({@code DatabasePlugin.unmigratedTraits}). */
        STRUCTURE
    }

    /**
     * Come confrontare.
     *
     * @param ignoreCase i nomi degli oggetti si confrontano senza distinguere maiuscole e minuscole
     * @param ignoreComments i commenti non contano
     * @param compareIndexes gli indici contano (servono tabelle lette con gli indici)
     */
    public record Options(boolean ignoreCase, boolean ignoreComments, boolean compareIndexes) {
        /** Senza distinguere maiuscole, commenti e indici compresi. */
        public static final Options DEFAULT = new Options(true, false, true);
    }

    /**
     * Una differenza dentro una tabella.
     *
     * @param type di che cosa è
     * @param name nome dell'oggetto
     * @param change tipo di differenza
     * @param source descrizione nella sorgente, vuota se non c'è
     * @param target descrizione nella destinazione, vuota se non c'è
     */
    public record ItemDifference(ItemType type, String name, Change change, String source, String target) {}

    /**
     * Il confronto di una tabella.
     *
     * @param name nome della tabella (quello della sorgente, se c'è)
     * @param change tipo di differenza
     * @param source la tabella nella sorgente, o {@code null}
     * @param target la tabella nella destinazione, o {@code null}
     * @param items le differenze dentro la tabella, vuota se è uguale, aggiunta o tolta
     */
    public record TableDifference(String name, Change change, TableInfo source, TableInfo target,
            List<ItemDifference> items) {
        /** Copia la lista. */
        public TableDifference {
            items = List.copyOf(items);
        }
    }

    /**
     * L'esito del confronto.
     *
     * @param tables tutte le tabelle, in ordine di nome, uguali comprese
     * @param options le opzioni usate
     */
    public record Result(List<TableDifference> tables, Options options) {
        /** Copia la lista. */
        public Result {
            tables = List.copyOf(tables);
        }

        /** Le tabelle che non sono uguali. */
        public List<TableDifference> differences() {
            return tables.stream().filter(t -> t.change() != Change.SAME).toList();
        }

        /** Quante tabelle hanno questo tipo di differenza. */
        public long count(Change change) {
            return tables.stream().filter(t -> t.change() == change).count();
        }
    }

    /**
     * Confronta le tabelle della sorgente con quelle della destinazione.
     *
     * @throws IllegalStateException con il motivo nella lingua dell'interfaccia, se una tabella da creare o da
     *     cambiare è stata letta in un modo che non può essere vero (una colonna due volte, una chiave su una
     *     colonna che non c'è): uno script scritto su quella lettura toglierebbe una chiave senza poterla
     *     ricreare
     */
    public static Result compare(List<TableInfo> source, List<TableInfo> target, Options options) {
        return compare(source, target, Map.of(), Map.of(), options);
    }

    /**
     * Come {@link #compare(List, List, Options)}, con le proprietà che {@link TableInfo} non dice: due tabelle
     * che le hanno diverse sono cambiate, e una tabella nuova le dichiara.
     *
     * @param sourceTraits per nome di tabella della sorgente
     * @param targetTraits per nome di tabella della destinazione
     */
    public static Result compare(List<TableInfo> source, List<TableInfo> target, Map<String, String> sourceTraits,
            Map<String, String> targetTraits, Options options) {
        Map<String, TableInfo> src = byKey(source, t -> t.table().name(), options);
        Map<String, TableInfo> dst = byKey(target, t -> t.table().name(), options);
        TreeMap<String, Boolean> keys = new TreeMap<>();
        src.keySet().forEach(k -> keys.put(k, true));
        dst.keySet().forEach(k -> keys.put(k, true));
        List<TableDifference> out = new ArrayList<>();
        for (String key : keys.keySet()) {
            TableInfo s = src.get(key);
            TableInfo d = dst.get(key);
            if (d == null) {
                requireSound(s, false, true);
                String traits = sourceTraits.getOrDefault(s.table().name(), "");
                out.add(new TableDifference(s.table().name(), Change.ADDED, s, null, traits.isEmpty() ? List.of()
                        : List.of(structure(traits, ""))));
            } else if (s == null) {
                out.add(new TableDifference(d.table().name(), Change.REMOVED, null, d, List.of()));
            } else {
                List<ItemDifference> items = new ArrayList<>(compareTables(s, d, options));
                String st = sourceTraits.getOrDefault(s.table().name(), "");
                String dt = targetTraits.getOrDefault(d.table().name(), "");
                if (!st.equals(dt)) {
                    items.add(structure(st, dt));
                }
                if (!items.isEmpty()) {
                    boolean keyChanges = items.stream().anyMatch(i -> i.type() == ItemType.PRIMARY_KEY);
                    requireSound(s, options.ignoreCase(), keyChanges);
                    requireSound(d, options.ignoreCase(), keyChanges);
                }
                out.add(new TableDifference(s.table().name(), items.isEmpty() ? Change.SAME : Change.CHANGED, s, d,
                        items));
            }
        }
        out.sort(Comparator.comparing(t -> t.name().toLowerCase(Locale.ROOT)));
        return new Result(out, options);
    }

    private static ItemDifference structure(String source, String target) {
        Change change = target.isEmpty() ? Change.ADDED : source.isEmpty() ? Change.REMOVED : Change.CHANGED;
        return new ItemDifference(ItemType.STRUCTURE, "STRUCTURE", change, source, target);
    }

    /** I commenti dello script sulle proprietà che non scrive. */
    private static void notMigrated(TableDifference t, List<String> out) {
        for (ItemDifference i : t.items()) {
            if (i.type() != ItemType.STRUCTURE) {
                continue;
            }
            out.add(SqlComment.text(t.change() == Change.ADDED
                    ? I18n.t("features.compare.notMigratedNew", t.name(), i.source())
                    : I18n.t("features.compare.notMigrated", t.name(),
                            i.source().isEmpty() ? "—" : i.source(), i.target().isEmpty() ? "—" : i.target())));
        }
    }

    /**
     * Si ferma se la tabella, com'è stata letta, non può esistere.
     *
     * @param ignoreCase due colonne che cambiano solo per le maiuscole sono la stessa
     * @param key vero se lo script scrive la chiave primaria
     */
    private static void requireSound(TableInfo info, boolean ignoreCase, boolean key) {
        String table = info.table().qualifiedName();
        Map<String, String> seen = new HashMap<>();
        for (ColumnDef c : info.columns()) {
            String other = seen.putIfAbsent(ignoreCase ? c.name().toLowerCase(Locale.ROOT) : c.name(), c.name());
            if (other != null) {
                throw new IllegalStateException(other.equals(c.name())
                        ? I18n.t("features.compare.repeatedColumn", table, other)
                        : I18n.t("features.compare.caseColumns", table, other, c.name()));
            }
        }
        if (!key) {
            return;
        }
        Set<String> inKey = new HashSet<>();
        for (String column : info.primaryKey()) {
            boolean known = info.columns().stream().anyMatch(c -> c.name().equalsIgnoreCase(column));
            if (!known || !inKey.add(column)) {
                throw new IllegalStateException(I18n.t("features.compare.brokenKey", table,
                        String.join(", ", info.primaryKey())));
            }
        }
    }

    /** Le differenze tra due tabelle con lo stesso nome. */
    public static List<ItemDifference> compareTables(TableInfo source, TableInfo target, Options options) {
        List<ItemDifference> out = new ArrayList<>();
        Map<String, ColumnDef> sc = byKey(columns(source), ColumnDef::name, options);
        Map<String, ColumnDef> tc = byKey(columns(target), ColumnDef::name, options);
        for (var e : sc.entrySet()) {
            ColumnDef t = tc.get(e.getKey());
            String s = describe(e.getValue(), options);
            if (t == null) {
                out.add(new ItemDifference(ItemType.COLUMN, e.getValue().name(), Change.ADDED, s, ""));
            } else if (!SqlNames.foldCase(s).equals(SqlNames.foldCase(describe(t, options)))) {
                out.add(new ItemDifference(ItemType.COLUMN, e.getValue().name(), Change.CHANGED, s,
                        describe(t, options)));
            }
        }
        for (var e : tc.entrySet()) {
            if (!sc.containsKey(e.getKey())) {
                out.add(new ItemDifference(ItemType.COLUMN, e.getValue().name(), Change.REMOVED, "",
                        describe(e.getValue(), options)));
            }
        }
        List<String> spk = normalize(source.primaryKey(), options);
        List<String> tpk = normalize(target.primaryKey(), options);
        if (!spk.equals(tpk)) {
            Change c = tpk.isEmpty() ? Change.ADDED : spk.isEmpty() ? Change.REMOVED : Change.CHANGED;
            out.add(new ItemDifference(ItemType.PRIMARY_KEY, "PRIMARY KEY", c, String.join(", ",
                    source.primaryKey()), String.join(", ", target.primaryKey())));
        }
        if (options.compareIndexes()) {
            compareNamed(out, ItemType.INDEX, indexes(source), indexes(target), options);
        }
        compareNamed(out, ItemType.FOREIGN_KEY, foreignKeys(source, options), foreignKeys(target, options), options);
        if (!options.ignoreComments() && !source.comment().equals(target.comment())) {
            out.add(new ItemDifference(ItemType.COMMENT, "COMMENT", Change.CHANGED, source.comment(),
                    target.comment()));
        }
        return out;
    }

    /** Il nome per abbinare, il valore per confrontare e la descrizione per chi legge. */
    private record Named<T>(String name, T value, String description) {}

    private static <T> void compareNamed(List<ItemDifference> out, ItemType type, List<Named<T>> source,
            List<Named<T>> target, Options options) {
        var s = byKey(source, Named::name, options);
        var t = byKey(target, Named::name, options);
        for (var e : s.entrySet()) {
            Named<T> item = e.getValue();
            Named<T> other = t.get(e.getKey());
            if (other == null) {
                out.add(new ItemDifference(type, item.name(), Change.ADDED, item.description(), ""));
            } else if (!item.value().equals(other.value())) {
                out.add(new ItemDifference(type, item.name(), Change.CHANGED, item.description(), other.description()));
            }
        }
        for (var e : t.entrySet()) {
            if (!s.containsKey(e.getKey())) {
                out.add(new ItemDifference(type, e.getValue().name(), Change.REMOVED, "", e.getValue().description()));
            }
        }
    }

    /** Le colonne, con le formule senza il nome dello schema: una funzione dello schema stesso è la stessa cosa. */
    private static List<ColumnDef> columns(TableInfo info) {
        String schema = info.table().schema();
        return info.columns().stream().map(c -> !c.generated() ? c : new ColumnDef(c.name(), c.typeName(),
                c.jdbcType(), c.size(), c.scale(), c.nullable(), SqlNames.moved(c.defaultValue(), schema, null),
                c.autoIncrement(), c.comment(), c.ordinal(), true, SqlNames.moved(c.generation(), schema, null)))
                .toList();
    }

    /** Gli indici senza quello che coincide con la chiave primaria. */
    private static List<Named<String>> indexes(TableInfo info) {
        // Un tipo o una funzione dello schema stesso è la stessa cosa nei due schemi: il nome dello schema non conta.
        String schema = info.table().schema();
        return info.indexes().stream().map(i -> i.detail() == null ? i : i.withDetail(i.detail().moved(schema, null)))
                .filter(i -> !(i.uniqueEverywhere() && i.columns().equals(info.primaryKey())))
                .map(SchemaComparison::index).toList();
    }

    /**
     * I riferimenti locali seguono la tabella durante la copia. Per confrontarli si omette lo
     * schema, conservando quello delle chiavi esterne ad altri schemi. Nella vista si mostrano
     * sempre i nomi effettivi dei due lati.
     */
    private static List<Named<ForeignKeyDef>> foreignKeys(TableInfo info, Options options) {
        String schema = info.table().schema();
        String owner = schema == null || schema.isEmpty() ? info.table().catalog() : schema;
        return info.foreignKeys().stream().map(fk -> {
            String ref = fk.refSchema();
            boolean local = localReference(ref, owner);
            var value = new ForeignKeyDef("", normalize(fk.columns(), options), local ? null : normalize(ref, options),
                    normalize(fk.refTable(), options), normalize(fk.refColumns(), options), fk.onUpdate(), fk.onDelete());
            return new Named<>(fkKey(fk), value, describe(fk, local ? owner : ref));
        }).toList();
    }

    /** Lo stesso criterio nel confronto e nello spostamento del vincolo sulla destinazione. */
    private static boolean localReference(String ref, String schema) {
        return ref == null || ref.isEmpty() || ref.equals(schema);
    }

    /** Una chiave esterna senza nome si riconosce dalle colonne. */
    private static String fkKey(ForeignKeyDef fk) {
        return fk.name().isEmpty() ? "(" + String.join(", ", fk.columns()) + ")" : fk.name();
    }

    /** Il testo che descrive una colonna: tipo, NOT NULL, default, generazione, commento. */
    static String describe(ColumnDef c, Options options) {
        StringBuilder sb = new StringBuilder(SqlNames.foldCase(DdlWriter.typeOf(c)));
        if (!c.nullable()) {
            sb.append(" NOT NULL");
        }
        if (!c.generation().isEmpty()) {
            // Il predefinito nomina la sequenza della colonna, che cambia da uno schema all'altro.
            sb.append(' ').append(c.generation());
        } else if (c.generated()) {
            // Non tutti i cataloghi dicono la formula; che la colonna sia calcolata si dice comunque.
            sb.append(" GENERATED ALWAYS").append(c.defaultValue() == null || c.defaultValue().isBlank() ? ""
                    : " AS (" + c.defaultValue().strip() + ")");
        } else {
            if (c.defaultValue() != null && !c.defaultValue().isBlank()) {
                sb.append(" DEFAULT ").append(c.defaultValue().strip());
            }
            if (c.autoIncrement()) {
                sb.append(" AUTO");
            }
        }
        if (!options.ignoreComments() && !c.comment().isEmpty()) {
            sb.append(" -- ").append(c.comment());
        }
        return sb.toString();
    }

    private static Named<String> index(IndexDef i) {
        String text = (i.unique() ? "UNIQUE " : "") + i.description();
        return new Named<>(i.name(), text, text);
    }

    private static String describe(ForeignKeyDef fk, String schema) {
        String cols = String.join(", ", fk.columns());
        String refs = String.join(", ", fk.refColumns());
        String table = schema == null || schema.isEmpty() ? fk.refTable() : schema + "." + fk.refTable();
        return "(" + cols + ") → " + table + " (" + refs + ")"
                + (fk.onUpdate().equals("NO ACTION") ? "" : " ON UPDATE " + fk.onUpdate())
                + (fk.onDelete().equals("NO ACTION") ? "" : " ON DELETE " + fk.onDelete());
    }

    private static List<String> normalize(List<String> names, Options options) {
        return options.ignoreCase() ? names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList() : names;
    }

    private static String normalize(String name, Options options) {
        return options.ignoreCase() ? name.toLowerCase(Locale.ROOT) : name;
    }

    private static <T> Map<String, T> byKey(List<T> items, Function<T, String> name, Options options) {
        Map<String, T> out = new LinkedHashMap<>();
        for (T item : items) {
            out.putIfAbsent(normalize(name.apply(item), options), item);
        }
        return out;
    }

    // ------------------------------------------------------------------ script di migrazione

    /**
     * Lo script che porta la destinazione alla sorgente: crea le tabelle
     * aggiunte (le chiavi esterne dopo tutte le tabelle, o dentro il
     * {@code CREATE TABLE} dove non si possono aggiungere dopo), modifica quelle
     * cambiate e toglie quelle tolte, quelle che puntano prima di quelle
     * puntate. Senza {@code includeDrops} i {@code DROP TABLE} restano
     * commentati.
     *
     * @param result l'esito del confronto
     * @param dialect il dialetto della destinazione
     * @param sourceSchema lo schema della sorgente, o {@code null}: le chiavi
     *     esterne che puntano lì si spostano sullo schema di destinazione
     * @param targetCatalog il catalogo della destinazione, o {@code null}
     * @param targetSchema lo schema della destinazione, o {@code null}
     * @param includeDrops vero per togliere davvero le tabelle che la sorgente non ha
     */
    public static List<String> migration(Result result, DdlDialect dialect, String sourceSchema,
            String targetCatalog, String targetSchema, boolean includeDrops) {
        List<String> creates = new ArrayList<>();
        List<String> foreignKeys = new ArrayList<>();
        List<String> alters = new ArrayList<>();
        for (TableDifference t : result.tables()) {
            switch (t.change()) {
                // Le tabelle nuove si scrivono insieme: il loro ordine può dipendere dalle chiavi esterne.
                case ADDED -> { }
                // Le tabelle tolte si scrivono insieme alla fine: il loro ordine dipende dalle chiavi esterne.
                case REMOVED -> { }
                case CHANGED -> {
                    TableSpec before = TableSpec.fromTableInfo(t.target());
                    TableRef ref = new TableRef(targetCatalog, targetSchema, before.table().name());
                    before = before.withTable(ref);
                    TableSpec after = retarget(TableSpec.fromTableInfo(t.source()), ref, sourceSchema, targetSchema);
                    after = keepUnwritable(before, align(before, after, result.options()), dialect, alters);
                    notMigrated(t, alters);
                    alters.addAll(TableDiff.alterStatements(before, after, dialect));
                }
                case SAME -> { }
            }
        }
        creates(result, dialect, sourceSchema, targetCatalog, targetSchema, creates, foreignKeys);
        // Con le chiavi dentro il CREATE, la tabella puntata deve avere già la forma nuova, e dopo il motore può
        // rifiutarsi di cambiarla. Altrove sono le modifiche ad aggiungere chiavi verso le tabelle nuove.
        List<String> out = new ArrayList<>(dialect.altersForeignKeys() ? creates : alters);
        out.addAll(dialect.altersForeignKeys() ? alters : creates);
        out.addAll(foreignKeys);
        out.addAll(drops(result, dialect, targetCatalog, targetSchema, includeDrops, alters));
        return out;
    }

    /**
     * I {@code CREATE TABLE}. Le chiavi esterne vanno in {@code foreignKeys}, da aggiungere quando le tabelle ci sono
     * tutte. Dove il motore le dichiara solo nella creazione stanno nella tabella, con le puntate create prima; in
     * {@code foreignKeys} restano quelle che così non si possono scrivere, con il commento che lo dice: anche una
     * verso colonne che non sono la chiave primaria, perché gli indici unici nascono dopo e il motore la rifiuta.
     */
    private static void creates(Result result, DdlDialect dialect, String sourceSchema, String targetCatalog,
            String targetSchema, List<String> creates, List<String> foreignKeys) {
        Map<String, TableDifference> added = new LinkedHashMap<>();
        // Le tabelle che una chiave può già nominare, con la loro chiave primaria, senza contare le maiuscole.
        Map<String, List<String>> ready = new HashMap<>();
        for (TableDifference t : result.tables()) {
            if (t.change() == Change.ADDED) {
                added.put(t.source().table().name(), t);
            } else if (t.change() != Change.REMOVED) {
                // Dove le chiavi esterne non si cambiano la primaria che c'è resta; se manca, lo script l'ha aggiunta.
                TableInfo owner = t.target().primaryKey().isEmpty() ? t.source() : t.target();
                ready.put(t.target().table().name().toLowerCase(Locale.ROOT), lower(owner.primaryKey()));
            }
        }
        boolean inline = !dialect.altersForeignKeys();
        List<String> names = inline
                ? new TableOrder(added.values().stream().map(TableDifference::source).toList()).referencedFirst()
                : List.copyOf(added.keySet());
        for (String name : names) {
            TableDifference t = added.get(name);
            TableRef ref = new TableRef(targetCatalog, targetSchema, name);
            TableSpec spec = retarget(TableSpec.fromTableInfo(t.source()), ref, sourceSchema, targetSchema);
            if (!result.options().compareIndexes()) {
                spec = spec.withIndexes(List.of());
            }
            spec = plainWhereUnwritable(spec, dialect, creates);
            notMigrated(t, creates);
            ready.put(name.toLowerCase(Locale.ROOT), lower(t.source().primaryKey()));
            List<ForeignKeySpec> within = new ArrayList<>();
            for (int i = 0; i < spec.foreignKeys().size(); i++) {
                ForeignKeySpec fk = spec.foreignKeys().get(i);
                ForeignKeyDef read = t.source().foreignKeys().get(i);
                boolean writable = inline && (localReference(read.refSchema(), sourceSchema)
                        ? dialect.referencesMissingTables()
                                || lower(read.refColumns()).equals(ready.get(read.refTable().toLowerCase(Locale.ROOT)))
                        : dialect.qualifiesReferences());
                List<String> rejected = writable ? dialect.rejectedForeignKey(ref, fk) : List.of();
                creates.addAll(rejected);
                if (writable && rejected.isEmpty()) {
                    within.add(fk);
                } else {
                    foreignKeys.addAll(dialect.addForeignKey(ref, fk));
                }
            }
            creates.addAll(dialect.createTable(spec.withForeignKeys(within)));
        }
    }

    private static List<String> lower(List<String> names) {
        return names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList();
    }

    /**
     * I {@code DROP TABLE}, con le tabelle che puntano prima di quelle puntate. Le chiavi che si puntano a giro si
     * tolgono prima; quelle di tabelle che restano, se lo script non le ha già tolte, si segnalano.
     *
     * @param alters le modifiche alle tabelle che restano, eseguite prima dei {@code DROP}
     */
    private static List<String> drops(Result result, DdlDialect dialect, String targetCatalog, String targetSchema,
            boolean includeDrops, List<String> alters) {
        Map<String, TableInfo> removed = new LinkedHashMap<>();
        result.tables().stream().filter(t -> t.change() == Change.REMOVED)
                .forEach(t -> removed.put(t.target().table().name(), t.target()));
        List<String> out = new ArrayList<>();
        for (TableDifference t : result.tables()) {
            if (t.change() == Change.ADDED || t.change() == Change.REMOVED) {
                continue;
            }
            TableRef ref = new TableRef(targetCatalog, targetSchema, t.target().table().name());
            List<ForeignKeySpec> specs = TableSpec.fromTableInfo(t.target()).foreignKeys();
            for (int i = 0; i < specs.size(); i++) {
                var parent = TableOrder.referenced(t.target(), t.target().foreignKeys().get(i), removed.keySet());
                if (parent.isPresent() && !written(alters, dialect.dropForeignKey(ref, specs.get(i)))) {
                    out.add("-- " + I18n.t("features.compare.dropReferenced", ref.name(), parent.get()));
                }
            }
        }
        TableOrder order = new TableOrder(List.copyOf(removed.values()));
        List<String> cyclic = new ArrayList<>();
        Set<String> inCycle = new LinkedHashSet<>();
        for (TableInfo t : removed.values()) {
            String name = t.table().name();
            TableRef ref = new TableRef(targetCatalog, targetSchema, name);
            List<ForeignKeySpec> specs = TableSpec.fromTableInfo(t).foreignKeys();
            for (int i = 0; i < specs.size(); i++) {
                var parent = TableOrder.referenced(t, t.foreignKeys().get(i), removed.keySet());
                if (parent.isPresent() && order.cyclic(name, parent.get())) {
                    inCycle.add(name);
                    cyclic.addAll(dialect.dropForeignKey(ref, specs.get(i)));
                }
            }
        }
        if (!inCycle.isEmpty()) {
            out.add("-- " + I18n.t("features.compare.dropCycle", String.join(", ", inCycle)));
        }
        List<String> statements = new ArrayList<>(cyclic);
        for (String name : order.referencingFirst()) {
            statements.addAll(dialect.dropTable(new TableRef(targetCatalog, targetSchema, name)));
        }
        for (String s : statements) {
            out.add(includeDrops || s.startsWith("--") ? s : SqlComment.text(s) + ";");
        }
        return out;
    }

    /** Vero se lo script ha già le istruzioni, e non sono solo il commento che il motore non sa farlo. */
    private static boolean written(List<String> script, List<String> statements) {
        return statements.stream().anyMatch(s -> !s.startsWith("--")) && script.containsAll(statements);
    }

    /** La struttura della sorgente sulla tabella di destinazione, con chiavi esterne e indici spostati di schema. */
    private static TableSpec retarget(TableSpec spec, TableRef ref, String sourceSchema, String targetSchema) {
        List<ForeignKeySpec> fks = spec.foreignKeys().stream()
                .map(fk -> localReference(fk.refSchema(), sourceSchema)
                        ? fk.withRefSchema(targetSchema) : fk)
                .toList();
        List<IndexSpec> indexes = spec.indexes().stream().map(i -> i.moved(sourceSchema, targetSchema)).toList();
        List<ColumnSpec> columns = spec.columns().stream().map(c -> !c.generated() ? c
                : c.withValue(SqlNames.moved(c.defaultValue(), sourceSchema, targetSchema),
                        SqlNames.moved(c.generation(), sourceSchema, targetSchema), true)).toList();
        return spec.withTable(ref).withForeignKeys(fks).withIndexes(indexes).withColumns(columns);
    }

    /**
     * La tabella da creare, dove il motore non sa scrivere una formula: la colonna nasce normale, senza la
     * formula come predefinito, e {@code out} lo dice prima dell'istruzione.
     */
    private static TableSpec plainWhereUnwritable(TableSpec spec, DdlDialect dialect, List<String> out) {
        return spec.withColumns(spec.columns().stream().map(c -> {
            if (!c.generated() || dialect.writesComputed(c)) {
                return c;
            }
            out.add("-- " + I18n.t("features.compare.computedPlain", c.name(), spec.table().name()));
            return c.withValue("", "", false);
        }).toList());
    }

    /**
     * La tabella da cambiare, dove il motore non sa scrivere una formula: la colonna resta calcolata, o normale,
     * com'è nella destinazione, e {@code out} lo dice.
     */
    private static TableSpec keepUnwritable(TableSpec before, TableSpec after, DdlDialect dialect,
            List<String> out) {
        return after.withColumns(after.columns().stream().map(c -> {
            if (c.isNew()) {
                return plainWhereUnwritable(after.withColumns(List.of(c)), dialect, out).columns().getFirst();
            }
            ColumnSpec old = before.column(c.originalName()).orElseThrow();
            boolean writable = (!c.generated() || dialect.writesComputed(c))
                    && (!old.generated() || dialect.writesComputed(old));
            boolean same = c.generated() == old.generated() && (!c.generated()
                    || c.generation().equals(old.generation()) && c.defaultValue().equals(old.defaultValue()));
            if (writable || same) {
                return c;
            }
            out.add("-- " + I18n.t("features.compare.computedKept", c.name(), after.table().name()));
            return c.withValue(old.defaultValue(), old.generation(), old.generated());
        }).toList());
    }

    /**
     * Adatta la sorgente alla destinazione perché la differenza contenga solo
     * ciò che il confronto considera: le colonne con lo stesso nome (anche con
     * maiuscole diverse, se si ignorano) sono la stessa colonna, e ciò che le
     * opzioni ignorano si prende dalla destinazione.
     */
    private static TableSpec align(TableSpec before, TableSpec after, Options options) {
        List<ColumnSpec> columns = new ArrayList<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (ColumnSpec c : after.columns()) {
            ColumnSpec old = before.columns().stream().filter(b -> options.ignoreCase()
                    ? b.name().equalsIgnoreCase(c.name()) : b.name().equals(c.name())).findFirst().orElse(null);
            if (old == null) {
                columns.add(c.withOriginalName(null));
                continue;
            }
            // Stesso nome: niente rinomina solo per le maiuscole, e il tipo resta com'è se è lo stesso.
            names.put(c.name(), old.name());
            boolean sameType = c.sameType(old);
            ColumnSpec same = new ColumnSpec(old.name(), old.name(), sameType ? old.type() : c.type(),
                    sameType ? old.length() : c.length(), sameType ? old.scale() : c.scale(), c.notNull(),
                    c.defaultValue(), c.primaryKey(), c.autoIncrement(), c.comment(), c.generation(),
                    c.generated(), c.keyPosition());
            columns.add(options.ignoreComments() ? same.withComment(old.comment()) : same);
        }
        TableSpec out = after.withColumns(columns)
                .withIndexes(after.indexes().stream().map(i -> i.withColumns(rename(i.columns(), names)))
                        .toList())
                .withForeignKeys(after.foreignKeys().stream().map(fk -> new ForeignKeySpec(fk.name(),
                        rename(fk.columns(), names), fk.refSchema(), fk.refTable(), fk.refColumns(), fk.onUpdate(),
                        fk.onDelete())).toList());
        if (!options.compareIndexes()) {
            out = out.withIndexes(before.indexes());
        }
        if (options.ignoreComments()) {
            out = out.withComment(before.comment());
        }
        return out;
    }

    private static List<String> rename(List<String> columns, Map<String, String> names) {
        return columns.stream().map(n -> names.getOrDefault(n, n)).toList();
    }
}
