package deer.client.engine;

import deer.client.db.DatabasePlugin;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Il confronto fra le righe di adesso e quelle di una copia, e lo script per rimetterle com'erano. */
public final class RestorePreview {
    /** In che stato è una riga della copia. */
    public enum State {
        /** È come l'ha lasciata la modifica: si può rimettere. */
        RESTORABLE,
        /** Qualcun altro l'ha cambiata dopo: resta fuori finché non la si sceglie. */
        CHANGED,
        /** È già come prima: non c'è niente da fare. */
        ALREADY
    }

    /**
     * Una riga.
     *
     * @param key i valori della chiave
     * @param before com'era
     * @param current com'è adesso, o {@code null} se non c'è
     * @param state lo stato
     */
    public record Row(List<Object> key, List<Object> before, List<Object> current, State state) {}

    private final RestoreCopy copy;
    private final TableInfo info;
    private final List<Row> rows;

    private RestorePreview(RestoreCopy copy, TableInfo info, List<Row> rows) {
        this.copy = copy;
        this.info = info;
        this.rows = rows;
    }

    /** Confronta la copia con le righe lette adesso, con le stesse colonne. */
    static RestorePreview of(RestoreCopy copy, TableInfo info, List<List<Object>> current) {
        Map<List<String>, List<Object>> after = byKey(copy, copy.after());
        Map<List<String>, List<Object>> now = byKey(copy, current);
        List<Row> rows = new ArrayList<>();
        for (List<Object> before : copy.before()) {
            List<String> id = id(copy, before);
            List<Object> c = now.get(id);
            State state = same(c, before) ? State.ALREADY : same(c, after.get(id)) ? State.RESTORABLE : State.CHANGED;
            rows.add(new Row(key(copy, before), before, c, state));
        }
        return new RestorePreview(copy, info, Collections.unmodifiableList(rows));
    }

    /** Le righe della copia. */
    public List<Row> rows() {
        return rows;
    }

    /** Le colonne, nell'ordine dei valori. */
    public List<String> columns() {
        return copy.columns();
    }

    /** Lo script predefinito: solo le righe che nessun altro ha cambiato. Non esegue niente. */
    public String script(DatabasePlugin plugin) {
        return script(plugin, Set.of());
    }

    /**
     * Lo script inverso. Non esegue niente.
     *
     * @param plugin il database
     * @param alsoChanged le posizioni, in {@link #rows()}, delle righe cambiate da altri da includere
     * @return lo script, vuoto se non c'è niente da rimettere
     */
    public String script(DatabasePlugin plugin, Set<Integer> alsoChanged) {
        List<Integer> keys = copy.keys().stream().map(copy.columns()::indexOf).toList();
        List<DataCompare.Difference> differences = new ArrayList<>();
        long inserted = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.state() == State.ALREADY || row.state() == State.CHANGED && !alsoChanged.contains(i)) {
                continue;
            }
            if (row.current() == null) {
                inserted++;
                differences.add(new DataCompare.Difference(DataCompare.Kind.ONLY_LEFT, row.key(), row.before(), null,
                        List.of()));
            } else {
                List<Integer> changed = new ArrayList<>();
                for (int c = 0; c < copy.columns().size(); c++) {
                    if (!DataCompare.sameValue(row.before().get(c), row.current().get(c), false)) {
                        changed.add(c);
                    }
                }
                differences.add(new DataCompare.Difference(DataCompare.Kind.DIFFERENT, row.key(), row.before(),
                        row.current(), changed));
            }
        }
        if (differences.isEmpty()) {
            return "";
        }
        List<Integer> types = copy.types().stream().map(t -> plugin.columnTypesBind() ? t : Types.OTHER).toList();
        var result = new DataCompare.Result(copy.columns(), copy.columns(), types, keys, List.of(), List.of(),
                differences.size(), differences.size() - inserted, inserted, 0, differences.size() - inserted, 0,
                differences, false);
        return DataCompareScript.script(result, plugin, info);
    }

    private static Map<List<String>, List<Object>> byKey(RestoreCopy copy, List<List<Object>> rows) {
        Map<List<String>, List<Object>> out = new LinkedHashMap<>();
        rows.forEach(r -> out.put(id(copy, r), r));
        return out;
    }

    private static List<Object> key(RestoreCopy copy, List<Object> row) {
        return copy.keys().stream().map(k -> row.get(copy.columns().indexOf(k))).toList();
    }

    private static List<String> id(RestoreCopy copy, List<Object> row) {
        return key(copy, row).stream().map(DataCompare::text).toList();
    }

    private static boolean same(List<Object> a, List<Object> b) {
        if (a == null || b == null) {
            return a == b;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!DataCompare.sameValue(a.get(i), b.get(i), false)) {
                return false;
            }
        }
        return true;
    }
}
