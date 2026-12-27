package deer.client.engine;

import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Il confronto di due schemi letti con
 * {@link deer.client.db.DatabasePlugin#tableInfo} o
 * {@link MetadataService#tableInfo}: per esempio lo stesso schema in sviluppo e
 * in produzione. Tabelle e colonne si accoppiano per nome senza contare le
 * maiuscole, perché motori diversi scrivono gli stessi nomi in modo diverso;
 * chiavi esterne e indici si confrontano per struttura (colonne, tabella
 * puntata, regole, unicità) e non per nome. Gli indici che coincidono con la
 * chiave primaria non si contano: li crea la chiave stessa.
 *
 * <p>Le informazioni di {@link MetadataService#schemaModel} non hanno indici:
 * confrontandole, gli indici risultano uguali.
 */
public final class SchemaDiff {
    private SchemaDiff() {}

    /**
     * Le differenze che portano {@code target} a essere come {@code source}.
     *
     * @param source le tabelle dello schema di riferimento
     * @param target le tabelle dello schema da aggiornare
     */
    public static SchemaDiffResult compare(List<TableInfo> source, List<TableInfo> target) {
        Map<String, TableInfo> sources = byName(source, t -> t.table().name());
        Map<String, TableInfo> targets = byName(target, t -> t.table().name());
        List<TableInfo> added = new ArrayList<>();
        List<SchemaDiffResult.TableDiff> changed = new ArrayList<>();
        sources.forEach((key, s) -> {
            TableInfo t = targets.get(key);
            if (t == null) {
                added.add(s);
            } else {
                SchemaDiffResult.TableDiff diff = compareTable(s, t);
                if (!diff.isEmpty()) {
                    changed.add(diff);
                }
            }
        });
        List<TableInfo> removed = new ArrayList<>();
        targets.forEach((key, t) -> {
            if (!sources.containsKey(key)) {
                removed.add(t);
            }
        });
        return new SchemaDiffResult(added, removed, changed);
    }

    /** Le differenze di una tabella presente nei due schemi. */
    public static SchemaDiffResult.TableDiff compareTable(TableInfo source, TableInfo target) {
        Map<String, ColumnDef> sc = byName(source.columns(), ColumnDef::name);
        Map<String, ColumnDef> tc = byName(target.columns(), ColumnDef::name);
        List<ColumnDef> addedColumns = new ArrayList<>();
        List<SchemaDiffResult.ColumnChange> changedColumns = new ArrayList<>();
        sc.forEach((key, s) -> {
            ColumnDef t = tc.get(key);
            if (t == null) {
                addedColumns.add(s);
                return;
            }
            boolean type = !DdlWriter.sameType(s, t);
            boolean nullable = s.nullable() != t.nullable();
            boolean def = !DdlWriter.sameDefault(s.defaultValue(), t.defaultValue())
                    || s.generated() != t.generated() || !s.generation().equals(t.generation());
            if (type || nullable || def) {
                changedColumns.add(new SchemaDiffResult.ColumnChange(s, t, type, nullable, def));
            }
        });
        List<ColumnDef> removedColumns = target.columns().stream()
                .filter(t -> !sc.containsKey(lower(t.name()))).toList();

        boolean pkChanged = !lower(source.primaryKey()).equals(lower(target.primaryKey()));

        Map<String, ForeignKeyDef> sf = byName(source.foreignKeys(), SchemaDiff::foreignKeyKey);
        Map<String, ForeignKeyDef> tf = byName(target.foreignKeys(), SchemaDiff::foreignKeyKey);
        List<ForeignKeyDef> addedFks = sf.entrySet().stream().filter(e -> !tf.containsKey(e.getKey()))
                .map(Map.Entry::getValue).toList();
        List<ForeignKeyDef> removedFks = tf.entrySet().stream().filter(e -> !sf.containsKey(e.getKey()))
                .map(Map.Entry::getValue).toList();

        Map<String, IndexDef> si = byIndexKey(source);
        Map<String, IndexDef> ti = byIndexKey(target);
        List<IndexDef> addedIdx = si.entrySet().stream().filter(e -> !ti.containsKey(e.getKey()))
                .map(Map.Entry::getValue).toList();
        List<IndexDef> removedIdx = ti.entrySet().stream().filter(e -> !si.containsKey(e.getKey()))
                .map(Map.Entry::getValue).toList();

        return new SchemaDiffResult.TableDiff(source, target, addedColumns, removedColumns, changedColumns, pkChanged,
                addedFks, removedFks, addedIdx, removedIdx);
    }

    private static List<IndexDef> indexesWithoutPrimaryKey(TableInfo info) {
        List<String> pk = lower(info.primaryKey());
        return info.indexes().stream().filter(i -> !(i.uniqueEverywhere() && lower(i.columns()).equals(pk))).toList();
    }

    private static String foreignKeyKey(ForeignKeyDef fk) {
        return lower(fk.columns()) + "->" + lower(fk.refTable()) + lower(fk.refColumns()) + " " + fk.onUpdate() + " "
                + fk.onDelete();
    }

    /**
     * Gli indici per ciò che fanno, non per il nome: colonne, condizione e
     * opzioni. I nomi delle colonne non distinguono le maiuscole, i testi del
     * server sì, perché possono contenere valori.
     */
    private static Map<String, IndexDef> byIndexKey(TableInfo info) {
        Map<String, IndexDef> out = new LinkedHashMap<>();
        for (IndexDef i : indexesWithoutPrimaryKey(info)) {
            IndexDetail d = i.detail() == null ? null : i.detail().moved(info.table().schema(), null);
            out.putIfAbsent((i.unique() ? "unique " : "") + lower(i.columns()) + (d == null || d.plain() ? ""
                    : " " + List.of(d.kind(), d.body(), d.predicate())), i);
        }
        return out;
    }

    /** Per chiave minuscola, nel primo ordine; a parità di chiave vince il primo. */
    private static <T> Map<String, T> byName(List<T> items, Function<T, String> name) {
        Map<String, T> out = new LinkedHashMap<>();
        for (T item : items) {
            out.putIfAbsent(lower(name.apply(item)), item);
        }
        return out;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static List<String> lower(List<String> list) {
        return list.stream().map(SchemaDiff::lower).toList();
    }
}
