package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.SqlComment;
import deer.client.db.SqlNames;
import deer.client.db.TableInfo;
import deer.client.db.ViewColumnUsage;
import java.util.ArrayDeque;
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
import java.util.stream.Collectors;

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
     * @param viewColumnUsage le viste che usano colonne nella destinazione
     */
    public record Result(List<TableDifference> tables, Options options, List<ViewColumnUsage> viewColumnUsage) {
        /** Copia la lista. */
        public Result {
            tables = List.copyOf(tables);
            viewColumnUsage = List.copyOf(viewColumnUsage);
        }

        public Result(List<TableDifference> tables, Options options) {
            this(tables, options, List.of());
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
     *     colonna che non c'è), o se «Ignora maiuscole» rende indistinguibili due nomi nello stesso schema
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
                requireSound(s, true);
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
                    requireSound(s, keyChanges);
                    requireSound(d, keyChanges);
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
     * @param key vero se lo script scrive la chiave primaria
     */
    private static void requireSound(TableInfo info, boolean key) {
        String table = info.table().qualifiedName();
        Set<String> seen = new HashSet<>();
        for (ColumnDef c : info.columns()) {
            if (!seen.add(c.name())) {
                throw new IllegalStateException(I18n.t("features.compare.repeatedColumn", table, c.name()));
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
            ColumnDef s = e.getValue();
            ColumnDef t = tc.get(e.getKey());
            if (t == null) {
                out.add(new ItemDifference(ItemType.COLUMN, s.name(), Change.ADDED, describe(s, options), ""));
            } else if (!sameColumn(s, t, options)) {
                out.add(new ItemDifference(ItemType.COLUMN, s.name(), Change.CHANGED, describe(s, options),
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
            compareNamed(out, ItemType.INDEX, indexes(source, options), indexes(target, options), options);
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

    /** Gli indici senza quello che implementa la chiave primaria. */
    private static List<Named<String>> indexes(TableInfo info, Options options) {
        // Un tipo o una funzione dello schema stesso è la stessa cosa nei due schemi: il nome dello schema non conta.
        String schema = info.table().schema();
        Set<String> columnNames = new HashSet<>();
        info.columns().forEach(column -> columnNames.add(column.name()));
        return info.indexes().stream().filter(i -> !i.isPrimaryKey(info.primaryKey()))
                .map(i -> i.detail() == null ? i : i.withDetail(i.detail().moved(schema, null)))
                .map(i -> index(i, columnNames, options)).toList();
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

    private static boolean sameColumn(ColumnDef source, ColumnDef target, Options options) {
        return (options.ignoreComments() || source.comment().equals(target.comment()))
                && SqlNames.foldCase(definition(source), options.ignoreCase())
                        .equals(SqlNames.foldCase(definition(target), options.ignoreCase()));
    }

    /** Il testo che descrive una colonna: tipo, NOT NULL, default, generazione, commento. */
    static String describe(ColumnDef c, Options options) {
        String definition = definition(c);
        return options.ignoreComments() || c.comment().isEmpty() ? definition : definition + " -- " + c.comment();
    }

    private static String definition(ColumnDef c) {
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
        return sb.toString();
    }

    private static Named<String> index(IndexDef i, Set<String> columnNames, Options options) {
        String unique = i.unique() ? "UNIQUE " : "";
        String description = unique + i.description();
        if (!options.ignoreCase() || i.detail() != null && !i.detail().body().isEmpty()) {
            return new Named<>(i.name(), description, description);
        }
        // Si normalizzano i nomi delle colonne, mentre il testo SQL può contenere espressioni o letterali.
        List<String> columns = i.columns().stream()
                .map(name -> columnNames.contains(name) ? normalize(name, options) : name).toList();
        IndexDef normalized = new IndexDef(i.name(), i.unique(), columns, i.detail(), i.constraint());
        return new Named<>(i.name(), unique + normalized.description(), description);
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
            String original = name.apply(item);
            T previous = out.putIfAbsent(normalize(original, options), item);
            if (previous != null) {
                String other = name.apply(previous);
                if (!other.equals(original)) {
                    throw new IllegalStateException(I18n.t("features.compare.caseNames", other, original,
                            I18n.t("features.compare.ignoreCase")));
                }
            }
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
        boolean altersForeignKeys = dialect.altersForeignKeys();
        Map<String, List<ViewColumnUsage>> views = result.viewColumnUsage().stream()
                .collect(Collectors.groupingBy(ViewColumnUsage::table));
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
                    warnAboutViews(before, after, views.getOrDefault(ref.name(), List.of()), dialect, alters);
                    alters.addAll(TableDiff.alterStatements(before, after, dialect,
                            altersForeignKeys ? foreignKeys : null));
                }
                case SAME -> { }
            }
        }
        creates(result, dialect, sourceSchema, targetCatalog, targetSchema, creates, foreignKeys);
        // Con le chiavi dentro il CREATE, la tabella puntata deve avere già la forma nuova.
        // Le chiavi aggiunte con ALTER vengono dopo tutte le tabelle, le chiavi primarie e gli indici.
        List<String> out = new ArrayList<>(altersForeignKeys ? creates : alters);
        out.addAll(altersForeignKeys ? alters : creates);
        out.addAll(foreignKeys);
        out.addAll(drops(result, dialect, targetCatalog, targetSchema, includeDrops, alters));
        return out;
    }

    /** Le viste sono un ostacolo solo per le colonne di cui lo script cambia il tipo. */
    private static void warnAboutViews(TableSpec before, TableSpec after, List<ViewColumnUsage> views,
            DdlDialect dialect, List<String> out) {
        for (ViewColumnUsage usage : views) {
            ColumnSpec oldColumn = before.column(usage.column()).orElse(null);
            ColumnSpec newColumn = after.column(usage.column()).orElse(null);
            if (oldColumn != null && newColumn != null && !oldColumn.sameType(newColumn)) {
                String view = dialect.qualified(new TableRef(null, usage.viewSchema(), usage.view()));
                String column = dialect.qualified(before.table()) + "." + dialect.quote(usage.column());
                out.add(SqlComment.text(I18n.t("features.compare.viewBlocksTypeChange", view, column)));
            }
        }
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
     * tolgono prima. Le chiavi delle tabelle che restano si segnalano se lo script non le ha tolte. Se il motore
     * applica le azioni {@code ON DELETE}, si commentano i DROP che potrebbero toccare le righe rimaste.
     *
     * @param alters le modifiche alle tabelle che restano, eseguite prima dei {@code DROP}
     */
    private static List<String> drops(Result result, DdlDialect dialect, String targetCatalog, String targetSchema,
            boolean includeDrops, List<String> alters) {
        Map<String, TableInfo> removed = new LinkedHashMap<>();
        result.tables().stream().filter(t -> t.change() == Change.REMOVED)
                .forEach(t -> removed.put(t.target().table().name(), t.target()));
        List<String> out = new ArrayList<>();
        Set<String> blocked = new LinkedHashSet<>();
        for (TableDifference t : result.tables()) {
            if (t.change() == Change.ADDED || t.change() == Change.REMOVED) {
                continue;
            }
            TableRef ref = new TableRef(targetCatalog, targetSchema, t.target().table().name());
            List<ForeignKeySpec> specs = TableSpec.fromTableInfo(t.target()).foreignKeys();
            for (int i = 0; i < specs.size(); i++) {
                ForeignKeyDef key = t.target().foreignKeys().get(i);
                var parent = TableOrder.referenced(t.target(), key, removed.keySet());
                if (parent.isPresent() && !written(alters, dialect.dropForeignKey(ref, specs.get(i)))) {
                    if (dialect.dropTableAppliesDeleteActions()) {
                        blocked.add(parent.get());
                        out.add(blockedDropNotice(ref.name(), parent.get(), key));
                    } else {
                        out.add(SqlComment.text(I18n.t("features.compare.dropReferenced", ref.name(), parent.get())));
                    }
                }
            }
        }
        blockReferencedDrops(removed, blocked, out);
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
        cyclic.forEach(s -> out.add(dropStatement(s, includeDrops)));
        for (String name : order.referencingFirst()) {
            boolean execute = includeDrops && !blocked.contains(name);
            for (String s : dialect.dropTable(new TableRef(targetCatalog, targetSchema, name))) {
                out.add(dropStatement(s, execute));
            }
        }
        return out;
    }

    /** Una tabella che non verrà tolta mantiene anche le proprie chiavi esterne. */
    private static void blockReferencedDrops(Map<String, TableInfo> removed, Set<String> blocked, List<String> out) {
        var pending = new ArrayDeque<>(blocked);
        while (!pending.isEmpty()) {
            String name = pending.removeFirst();
            TableInfo table = removed.get(name);
            for (ForeignKeyDef key : table.foreignKeys()) {
                var parent = TableOrder.referenced(table, key, removed.keySet());
                if (parent.isPresent() && blocked.add(parent.get())) {
                    pending.addLast(parent.get());
                    out.add(blockedDropNotice(name, parent.get(), key));
                }
            }
        }
    }

    private static String blockedDropNotice(String child, String parent, ForeignKeyDef key) {
        return SqlComment.text(I18n.t("features.compare.dropReferencedByDeleteAction", child, parent, key.onDelete()));
    }

    private static String dropStatement(String statement, boolean execute) {
        return execute || statement.startsWith("--") ? statement : SqlComment.text(statement) + ";";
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
        Map<String, ColumnSpec> existing = byKey(before.columns(), ColumnSpec::name, options);
        for (ColumnSpec c : after.columns()) {
            ColumnSpec old = existing.get(normalize(c.name(), options));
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
