package deer.client.engine;

import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Per una tabella che punta a se stessa: le righe nuove con i padri prima, quelle da togliere con i figli prima. */
final class SelfReferences {

    private SelfReferences() {}

    static DataCompare.Result sorted(DataCompare.Result r, TableInfo info) {
        List<DataCompare.Difference> out = new ArrayList<>(r.differences());
        for (ForeignKeyDef fk : info.foreignKeys()) {
            if (!fk.refTable().equalsIgnoreCase(info.table().name())) {
                continue;
            }
            List<Integer> child = positions(r.rightColumns(), fk.columns());
            List<Integer> parent = positions(r.rightColumns(), fk.refColumns());
            if (child.size() != fk.columns().size() || parent.size() != fk.refColumns().size()) {
                continue;
            }
            List<DataCompare.Difference> result = new ArrayList<>();
            for (DataCompare.Kind kind : DataCompare.Kind.values()) {
                List<DataCompare.Difference> same = out.stream().filter(d -> d.kind() == kind).toList();
                List<Object[]> rows = same.stream().map(d -> (d.left() != null ? d.left() : d.right()).toArray())
                        .toList();
                List<Integer> order = parentsFirst(rows, child, parent);
                if (kind == DataCompare.Kind.ONLY_RIGHT) {
                    order = order.reversed();
                }
                order.forEach(i -> result.add(same.get(i)));
            }
            out = result;
        }
        return new DataCompare.Result(r.columns(), r.rightColumns(), r.rightTypes(), r.keyColumns(),
                r.leftOnlyColumns(), r.rightOnlyColumns(), r.leftRows(), r.rightRows(), r.onlyLeft(), r.onlyRight(),
                r.different(), r.equal(), out, r.truncated(), r.ambiguousColumns());
    }

    private static List<Integer> positions(List<String> names, List<String> wanted) {
        List<Integer> out = new ArrayList<>();
        for (String w : wanted) {
            for (int i = 0; i < names.size(); i++) {
                if (names.get(i).equalsIgnoreCase(w)) {
                    out.add(i);
                    break;
                }
            }
        }
        return out;
    }

    /** Gli indici delle righe, ognuna dopo la riga dell'elenco a cui punta; senza ricorsione. */
    static List<Integer> parentsFirst(List<Object[]> rows, List<Integer> child, List<Integer> parent) {
        Map<String, Integer> byKey = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            byKey.put(key(rows.get(i), parent), i);
        }
        List<Integer> out = new ArrayList<>(rows.size());
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            List<Integer> chain = new ArrayList<>();
            Integer at = i;
            while (at != null && seen.add(at)) {
                chain.add(at);
                at = byKey.get(key(rows.get(at), child));
            }
            out.addAll(chain.reversed());
        }
        return out;
    }

    private static String key(Object[] row, List<Integer> columns) {
        StringBuilder sb = new StringBuilder();
        columns.forEach(i -> sb.append(Objects.toString(row[i])).append('\u0001'));
        return sb.toString();
    }
}
