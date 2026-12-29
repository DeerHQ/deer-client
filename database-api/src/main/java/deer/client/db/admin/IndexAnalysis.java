package deer.client.db.admin;

import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * L'analisi degli indici che non dipende dal motore: indici doppi, indici
 * coperti da un altro e chiavi esterne senza un indice che le regga. Lavora
 * sui metadati di {@link TableInfo}; per ogni problema propone l'istruzione
 * nel dialetto del plugin, senza eseguirla.
 *
 * <p>Togliere un indice unico toglie un vincolo: si propone solo quando i
 * metadati dimostrano che un altro indice impone la stessa cosa. Due indici
 * sono uguali se hanno le stesse colonne, con il nome esatto del catalogo, e
 * lo stesso {@link IndexDetail}: condizione, ordine, espressioni, tipo. Di un
 * indice letto solo in parte non si dice niente.
 *
 * <p>Un indice unico non si propone mai come coperto da un altro, perché il
 * vincolo che impone non lo darebbe nessun altro; tra due indici uguali si
 * propone di togliere quello non unico, o il secondo in ordine di nome se lo
 * sono entrambi, lasciando quello della chiave primaria. L'indice su cui si
 * regge un vincolo non si propone mai: il motore rifiuta di toglierlo, e due
 * indici uguali si distinguono solo dal catalogo.
 *
 * <p>L'ultimo indice che regge una chiave esterna non si propone, anche se
 * nessuno lo ha mai letto: MySQL e MariaDB rifiutano di toglierlo, e negli
 * altri motori l'analisi dopo proporrebbe di rifarlo.
 */
public final class IndexAnalysis {
    private IndexAnalysis() {}

    /** Tutti i problemi delle tabelle, nell'ordine delle tabelle. */
    public static List<IndexFinding> analyze(DatabasePlugin plugin, List<TableInfo> tables) {
        List<IndexFinding> out = new ArrayList<>();
        for (TableInfo t : tables) {
            out.addAll(redundant(plugin, t));
            out.addAll(foreignKeysWithoutIndex(plugin, t));
        }
        return out;
    }

    /** Gli indici doppi e quelli coperti da un altro indice della stessa tabella. */
    public static List<IndexFinding> redundant(DatabasePlugin plugin, TableInfo table) {
        List<IndexDef> indexes = usable(table.indexes()).stream().filter(i -> i.detail() != null).toList();
        List<IndexFinding> out = new ArrayList<>();
        Set<String> dropped = new HashSet<>();
        for (int i = 0; i < indexes.size(); i++) {
            for (int j = 0; j < indexes.size(); j++) {
                if (i == j) {
                    continue;
                }
                IndexDef a = indexes.get(i);
                IndexDef b = indexes.get(j);
                if (dropped.contains(a.name()) || dropped.contains(b.name())) {
                    continue;
                }
                List<String> ca = a.columns();
                List<String> cb = b.columns();
                if (ca.equals(cb) && a.detail().equals(b.detail())) {
                    // Si toglie «a» solo se è lui il meno importante dei due, e se «b» impone tutto ciò che impone lui.
                    if (!a.constraint() && (b.unique() || !a.unique()) && keepFirst(b, a, table)) {
                        dropped.add(a.name());
                        out.add(new IndexFinding(IndexFinding.Kind.DUPLICATE, table.table(), a.name(), b.name(),
                                a.columns(), a.predicate(), "", plugin.dropIndexSql(table.table(), a.name())));
                    }
                } else if (!a.unique() && !a.constraint() && ca.size() < cb.size() && cb.subList(0, ca.size()).equals(ca)
                        && onlyColumns(a) && onlyColumns(b) && a.predicate().equals(b.predicate())) {
                    dropped.add(a.name());
                    out.add(new IndexFinding(IndexFinding.Kind.OVERLAPPING, table.table(), a.name(), b.name(),
                            a.columns(), a.predicate(), "", plugin.dropIndexSql(table.table(), a.name())));
                }
            }
        }
        return out;
    }

    /**
     * Le chiavi esterne le cui colonne, in qualunque ordine, non sono
     * l'inizio di nessun indice (chiave primaria compresa): cancellare o
     * aggiornare una riga della tabella puntata costringe a leggere tutta
     * questa. Propone un indice sulle colonne della chiave.
     */
    public static List<IndexFinding> foreignKeysWithoutIndex(DatabasePlugin plugin, TableInfo table) {
        List<List<String>> prefixes = new ArrayList<>();
        for (IndexDef ix : usable(table.indexes())) {
            // Un indice con una condizione non trova le righe che lascia fuori.
            if (ix.predicate().isEmpty()) {
                prefixes.add(ix.columns());
            }
        }
        if (!table.primaryKey().isEmpty()) {
            prefixes.add(table.primaryKey());
        }
        List<IndexFinding> out = new ArrayList<>();
        for (ForeignKeyDef fk : table.foreignKeys()) {
            boolean covered = prefixes.stream().anyMatch(p -> covers(p, fk.columns()));
            if (!covered && !fk.columns().isEmpty()) {
                String name = indexName(table.table().name(), fk.columns());
                IndexDef proposal = new IndexDef(name, false, fk.columns());
                out.add(new IndexFinding(IndexFinding.Kind.FOREIGN_KEY_WITHOUT_INDEX, table.table(), name,
                        fk.name().isEmpty() ? fk.refTable() : fk.name(), fk.columns(), "", fk.refTable(),
                        plugin.createIndexSql(table.table(), proposal)));
            }
        }
        return out;
    }

    /**
     * Un indice mai usato, da una riga della query di {@link UnusedIndexes}.
     * Un indice unico non si propone: anche se nessuno lo legge, impone il vincolo.
     */
    public static IndexFinding unused(DatabasePlugin plugin, MetaNode table, String index, String detail) {
        return new IndexFinding(IndexFinding.Kind.UNUSED, table, index, "", List.of(), "", detail,
                plugin.dropIndexSql(table, index));
    }

    /**
     * I problemi trovati nelle tabelle e, dopo, gli indici mai usati: insieme
     * formano uno script solo, quindi un indice si toglie una volta, e non si
     * toglie quello che resta al posto di uno doppio o coperto. Un indice
     * unico non si propone nemmeno se la query del motore lo elenca, e nemmeno
     * l'ultimo che regge una chiave esterna, da una parte o dall'altra.
     *
     * @param tables le tabelle analizzate, con gli indici
     * @param found i problemi di {@link #analyze}
     * @param unused gli indici mai usati, da {@link #unused}
     */
    public static List<IndexFinding> withUnused(List<TableInfo> tables, List<IndexFinding> found,
            List<IndexFinding> unused) {
        Set<List<String>> decided = new HashSet<>();
        Set<List<String>> dropped = new HashSet<>();
        for (IndexFinding f : found) {
            if (f.kind() == IndexFinding.Kind.DUPLICATE || f.kind() == IndexFinding.Kind.OVERLAPPING) {
                decided.add(List.of(f.table().name(), f.index()));
                dropped.add(List.of(f.table().name(), f.index()));
                decided.add(List.of(f.table().name(), f.related()));
            }
        }
        List<IndexFinding> out = new ArrayList<>(found);
        for (IndexFinding f : unused) {
            Optional<IndexDef> index = tables.stream().filter(t -> t.table().name().equals(f.table().name()))
                    .flatMap(t -> t.indexes().stream()).filter(i -> i.name().equals(f.index())).findFirst();
            List<String> key = List.of(f.table().name(), f.index());
            if (index.map(i -> i.unique() || i.constraint()).orElse(false) || decided.contains(key)
                    || index.isPresent() && neededByForeignKey(index.get(), f.table().name(), tables, dropped)) {
                continue;
            }
            decided.add(key);
            dropped.add(key);
            out.add(index.map(i -> new IndexFinding(f.kind(), f.table(), f.index(), f.related(), i.columns(),
                    i.predicate(), f.detail(), f.script())).orElse(f));
        }
        return out;
    }

    /**
     * Vero se, tolto l'indice, una chiave esterna resterebbe senza: o quelle
     * della tabella, sulle colonne che puntano, o quelle delle altre tabelle
     * analizzate che la puntano, sulle colonne puntate (InnoDB vuole un indice
     * anche lì, e non sempre è unico).
     */
    private static boolean neededByForeignKey(IndexDef index, String table, List<TableInfo> tables,
            Set<List<String>> dropped) {
        List<List<String>> others = new ArrayList<>();
        List<List<String>> keys = new ArrayList<>();
        for (TableInfo t : tables) {
            boolean own = t.table().name().equals(table);
            if (own) {
                others.add(t.primaryKey());
                // Di un indice con altro oltre alle colonne non si sa se il motore lo accetta per il vincolo.
                usable(t.indexes()).stream()
                        .filter(i -> i.detail() != null && i.detail().plain() && !i.name().equals(index.name())
                                && !dropped.contains(List.of(table, i.name())))
                        .forEach(i -> others.add(i.columns()));
            }
            for (ForeignKeyDef fk : t.foreignKeys()) {
                if (own) {
                    keys.add(fk.columns());
                }
                if (table.equals(fk.refTable())) {
                    keys.add(fk.refColumns());
                }
            }
        }
        // InnoDB vuole le colonne nell'ordine della chiave: se questo indice le ha così, deve averle così un altro.
        return keys.stream().anyMatch(k -> startsWith(index.columns(), k)
                ? others.stream().noneMatch(c -> startsWith(c, k))
                : covers(index.columns(), k) && others.stream().noneMatch(c -> covers(c, k)));
    }

    private static boolean startsWith(List<String> columns, List<String> key) {
        return !key.isEmpty() && columns.size() >= key.size() && columns.subList(0, key.size()).equals(key);
    }

    /** Vero se le colonne della chiave, in qualunque ordine, sono l'inizio di queste. */
    private static boolean covers(List<String> columns, List<String> key) {
        Set<String> wanted = new HashSet<>(key);
        return !wanted.isEmpty() && columns.size() >= wanted.size()
                && new HashSet<>(columns.subList(0, wanted.size())).equals(wanted);
    }

    /** Il nome proposto per un indice nuovo: {@code tabella_colonne_idx}, senza caratteri strani. */
    static String indexName(String table, List<String> columns) {
        String raw = table + "_" + String.join("_", columns) + "_idx";
        String clean = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        return clean.length() > 60 ? clean.substring(0, 60) : clean;
    }

    /** Vero se, tra due indici uguali, conviene tenere {@code keep} e togliere {@code other}. */
    private static boolean keepFirst(IndexDef keep, IndexDef other, TableInfo table) {
        if (keep.constraint() != other.constraint()) {
            return keep.constraint();
        }
        boolean keepPk = isPrimaryKey(keep, table);
        boolean otherPk = isPrimaryKey(other, table);
        if (keepPk != otherPk) {
            return keepPk;
        }
        if (keep.unique() != other.unique()) {
            return keep.unique();
        }
        return keep.name().compareToIgnoreCase(other.name()) < 0;
    }

    private static boolean isPrimaryKey(IndexDef index, TableInfo table) {
        return !table.primaryKey().isEmpty()
                && index.uniqueEverywhere() && index.columns().equals(table.primaryKey());
    }

    private static List<IndexDef> usable(List<IndexDef> indexes) {
        return indexes.stream().filter(ix -> ix.name() != null && !ix.columns().isEmpty()
                && ix.columns().stream().allMatch(c -> c != null && !c.isBlank())).toList();
    }

    /** Vero se l'indice ha solo colonne in ordine crescente, con una condizione o senza. */
    private static boolean onlyColumns(IndexDef index) {
        return index.detail().kind().isEmpty() && index.detail().body().isEmpty();
    }
}
