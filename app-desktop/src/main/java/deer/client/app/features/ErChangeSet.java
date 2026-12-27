package deer.client.app.features;

import deer.client.app.widgets.ErColumn;
import deer.client.app.widgets.ErLink;
import deer.client.app.widgets.ErModel;
import deer.client.app.widgets.ErTable;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Le modifiche fatte nel diagramma ER in modalità di modifica (forward
 * engineering), senza interfaccia: tabelle nuove, colonne aggiunte o
 * cambiate, relazioni disegnate che diventano chiavi esterne. Le modifiche si
 * accumulano e diventano un solo script DDL, scritto con il {@link DdlDialect}
 * del database come nel progettista di tabelle: {@code CREATE TABLE} per le
 * tabelle nuove (quelle puntate prima), e {@link TableDiff#alterStatements}
 * per quelle esistenti. Lo script si mostra prima di eseguirlo.
 */
public final class ErChangeSet {
    private final Map<String, TableSpec> original = new LinkedHashMap<>();
    private final Map<String, TableSpec> current = new LinkedHashMap<>();
    private final Set<String> views = new HashSet<>();
    private final Set<String> created = new LinkedHashSet<>();

    /** Le tabelle dello schema, come le legge il diagramma. */
    public ErChangeSet(List<TableInfo> tables) {
        for (TableInfo t : tables) {
            TableSpec spec = TableSpec.fromTableInfo(t);
            String key = key(spec.table());
            original.put(key, spec);
            current.put(key, spec);
            if (t.table().kind() != deer.client.db.MetaKind.TABLE) {
                views.add(key);
            }
        }
    }

    /** L'identificatore di una tabella nel diagramma: schema e nome. */
    public static String key(TableRef ref) {
        return (ref.schema() == null ? "" : ref.schema()) + "." + ref.name();
    }

    /** Vero se ci sono modifiche da applicare. */
    public boolean isDirty() {
        if (!created.isEmpty()) {
            return true;
        }
        for (var e : original.entrySet()) {
            if (!e.getValue().equals(current.get(e.getKey()))) {
                return true;
            }
        }
        return false;
    }

    /** La struttura attuale di una tabella, modifiche comprese. */
    public Optional<TableSpec> table(String key) {
        return Optional.ofNullable(current.get(key));
    }

    /** Vero se la tabella è nuova, cioè non ancora nel database. */
    public boolean isNew(String key) {
        return created.contains(key);
    }

    /** Vero se l'oggetto è una vista: non si modifica. */
    public boolean isView(String key) {
        return views.contains(key);
    }

    /** Le tabelle nuove, nell'ordine in cui sono state aggiunte. */
    public List<String> createdTables() {
        return List.copyOf(created);
    }

    /**
     * Aggiunge una tabella nuova.
     *
     * @return l'identificatore della tabella nel diagramma
     * @throws IllegalArgumentException se il nome è vuoto, se c'è già o se le colonne non vanno bene
     */
    public String addTable(TableSpec spec) {
        if (spec.table().name().isBlank()) {
            throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.nameRequired"));
        }
        String key = key(spec.table());
        if (current.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(key))) {
            throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.exists", spec.table().name()));
        }
        checkColumns(spec.columns());
        current.put(key, spec);
        created.add(key);
        return key;
    }

    /**
     * Cambia le colonne di una tabella. Per una tabella esistente le colonne
     * che c'erano tengono il loro nome originale, così una rinomina resta una
     * rinomina.
     *
     * @throws IllegalArgumentException se la tabella è una vista o le colonne non vanno bene
     */
    public void setColumns(String key, List<ColumnSpec> columns) {
        TableSpec spec = current.get(key);
        Objects.requireNonNull(spec, key);
        if (views.contains(key)) {
            throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.viewReadOnly"));
        }
        checkColumns(columns);
        Set<String> names = new HashSet<>();
        columns.forEach(c -> names.add(c.name()));
        // Le chiavi esterne e gli indici che usano colonne tolte non restano.
        List<ForeignKeySpec> fks = spec.foreignKeys().stream().filter(fk -> names.containsAll(fk.columns()))
                .toList();
        // Una voce che non è mai stata una colonna è un'espressione: non è stata tolta.
        List<IndexSpec> indexes = spec.indexes().stream().filter(i -> i.columns().stream()
                .allMatch(c -> names.contains(c) || spec.column(c).isEmpty())).toList();
        current.put(key, spec.withColumns(columns).withForeignKeys(fks).withIndexes(indexes));
    }

    /**
     * Aggiunge una relazione: una chiave esterna di {@code childKey} verso
     * {@code parentKey}. Le colonne del figlio che non ci sono ancora si
     * aggiungono con il tipo delle colonne puntate.
     *
     * @throws IllegalArgumentException se le colonne non sono tante quante o non ci sono
     */
    public void addRelation(String childKey, List<String> childColumns, String parentKey, List<String> parentColumns,
            String name, String onDelete) {
        TableSpec child = current.get(childKey);
        TableSpec parent = current.get(parentKey);
        Objects.requireNonNull(child, childKey);
        Objects.requireNonNull(parent, parentKey);
        if (views.contains(childKey) || views.contains(parentKey)) {
            throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.viewReadOnly"));
        }
        if (childColumns.isEmpty() || childColumns.size() != parentColumns.size()) {
            throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.relationColumns"));
        }
        List<ColumnSpec> columns = new ArrayList<>(child.columns());
        for (int i = 0; i < childColumns.size(); i++) {
            String c = childColumns.get(i);
            ColumnSpec target = parent.column(parentColumns.get(i)).orElseThrow(() -> new IllegalArgumentException(
                    deer.client.app.I18n.t("er.edit.relationColumns")));
            if (child.column(c).isEmpty()) {
                columns.add(new ColumnSpec(null, c, target.type(), target.length(), target.scale(), false, "",
                        false, false, ""));
            }
        }
        List<ForeignKeySpec> fks = new ArrayList<>(child.foreignKeys());
        // Lo schema si scrive anche quando è lo stesso: la tabella è quella scelta nel diagramma.
        fks.add(new ForeignKeySpec(name, childColumns, parent.table().schema(), parent.table().name(),
                parentColumns, null, onDelete));
        checkColumns(columns);
        current.put(childKey, child.withColumns(columns).withForeignKeys(fks));
    }

    /** Dimentica tutte le modifiche. */
    public void discard() {
        for (String k : created) {
            current.remove(k);
        }
        created.clear();
        current.putAll(original);
    }

    /**
     * Lo script DDL delle modifiche, istruzioni senza punto e virgola: prima
     * le tabelle nuove (con le loro chiavi esterne, quelle puntate prima),
     * poi le modifiche alle tabelle esistenti; le chiavi esterne tra tabelle
     * nuove che si puntano a vicenda si aggiungono alla fine.
     */
    public List<String> statements(DdlDialect dialect) {
        List<String> out = new ArrayList<>();
        List<String> later = new ArrayList<>();
        Set<String> done = new HashSet<>();
        for (String key : creationOrder()) {
            TableSpec spec = current.get(key);
            List<ForeignKeySpec> now = new ArrayList<>();
            for (ForeignKeySpec fk : spec.foreignKeys()) {
                String target = refKey(spec, fk);
                if (!created.contains(target) || done.contains(target) || target.equals(key)) {
                    now.add(fk);
                } else {
                    later.addAll(dialect.addForeignKey(spec.table(), fk));
                }
            }
            out.addAll(dialect.createTable(spec.withForeignKeys(now)));
            done.add(key);
        }
        for (var e : original.entrySet()) {
            if (created.contains(e.getKey())) {
                continue;
            }
            TableSpec after = current.get(e.getKey());
            if (!e.getValue().equals(after)) {
                out.addAll(TableDiff.alterStatements(e.getValue(), after, dialect));
            }
        }
        out.addAll(later);
        return out;
    }

    private List<String> creationOrder() {
        List<String> out = new ArrayList<>();
        Set<String> pending = new LinkedHashSet<>(created);
        boolean progress = true;
        while (!pending.isEmpty() && progress) {
            progress = false;
            for (String k : List.copyOf(pending)) {
                TableSpec spec = current.get(k);
                boolean ready = spec.foreignKeys().stream().map(fk -> refKey(spec, fk))
                        .allMatch(t -> t.equals(k) || !pending.contains(t));
                if (ready) {
                    out.add(k);
                    pending.remove(k);
                    progress = true;
                }
            }
        }
        out.addAll(pending);
        return out;
    }

    private static String refKey(TableSpec from, ForeignKeySpec fk) {
        String schema = fk.refSchema() != null ? fk.refSchema() : from.table().schema();
        return (schema == null ? "" : schema) + "." + fk.refTable();
    }

    private static void checkColumns(List<ColumnSpec> columns) {
        if (columns.isEmpty()) {
            throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.noColumns"));
        }
        Set<String> seen = new HashSet<>();
        for (ColumnSpec c : columns) {
            if (c.name().isBlank() || c.type().isBlank()) {
                throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.columnIncomplete"));
            }
            if (!seen.add(c.name().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(deer.client.app.I18n.t("er.edit.duplicateColumn", c.name()));
            }
        }
    }

    /**
     * Il modello del diagramma con le modifiche: le tabelle nuove hanno il
     * nome seguito da un asterisco, come le tabelle con modifiche da applicare.
     */
    public ErModel toModel() {
        List<ErTable> tables = new ArrayList<>();
        List<ErLink> links = new ArrayList<>();
        for (var e : current.entrySet()) {
            TableSpec spec = e.getValue();
            Set<String> fkCols = new HashSet<>();
            spec.foreignKeys().forEach(fk -> fkCols.addAll(fk.columns()));
            List<ErColumn> cols = new ArrayList<>();
            for (ColumnSpec c : spec.columns()) {
                cols.add(new ErColumn(c.name(), c.fullType().toLowerCase(Locale.ROOT), c.primaryKey(),
                        fkCols.contains(c.name()), !c.notNull()));
            }
            boolean changed = created.contains(e.getKey()) || !spec.equals(original.get(e.getKey()));
            String title = spec.table().name() + (views.contains(e.getKey()) ? " ◰" : "") + (changed ? " *" : "");
            tables.add(new ErTable(e.getKey(), title, spec.table().schema(), cols));
            for (ForeignKeySpec fk : spec.foreignKeys()) {
                links.add(new ErLink(e.getKey(), fk.columns(), refKey(spec, fk), fk.refColumns(), fk.name()));
            }
        }
        return new ErModel(tables, links);
    }
}
