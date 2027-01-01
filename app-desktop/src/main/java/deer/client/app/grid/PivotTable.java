package deer.client.app.grid;

import deer.client.db.Aggregation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Una tabella pivot calcolata sulle righe caricate: le combinazioni di
 * valori delle colonne «righe» diventano righe, quelle delle colonne
 * «colonne» diventano colonne, e ogni cella aggrega la colonna «valore» delle
 * righe che le appartengono. I totali si calcolano sui valori, non sommando
 * le celle: per una media sono la media vera.
 *
 * @param rowKeys le chiavi delle righe, ordinate
 * @param columnKeys le chiavi delle colonne, ordinate
 * @param cells {@code cells.get(r).get(c)}, {@code null} dove non ci sono righe
 * @param rowTotals il totale di ogni riga
 * @param columnTotals il totale di ogni colonna
 * @param grandTotal il totale generale
 */
public record PivotTable(List<List<Object>> rowKeys, List<List<Object>> columnKeys, List<List<Object>> cells,
        List<Object> rowTotals, List<Object> columnTotals, Object grandTotal) {
    /** Combinazioni massime di colonne: oltre, la pivot non si calcola. */
    public static final int MAX_COLUMNS = 500;
    /** Combinazioni massime di righe. */
    public static final int MAX_ROWS = 50_000;

    /** Troppe combinazioni per una tabella leggibile. */
    public static final class TooLargeException extends Exception {
        private static final long serialVersionUID = 1L;

        TooLargeException(String message) {
            super(message);
        }
    }

    /**
     * Calcola la pivot.
     *
     * @param rows le righe
     * @param rowDims le posizioni delle colonne che fanno le righe (anche nessuna)
     * @param columnDims le posizioni delle colonne che fanno le colonne (anche nessuna)
     * @param value la posizione della colonna da aggregare, -1 per contare le righe
     * @param function la funzione; con {@code value} -1 si usa {@code COUNT}
     * @throws TooLargeException se le combinazioni superano i limiti
     */
    public static PivotTable compute(List<List<Object>> rows, List<Integer> rowDims, List<Integer> columnDims,
            int value, Aggregation function) throws TooLargeException {
        Aggregation fn = value < 0 ? Aggregation.COUNT : function;
        Map<List<String>, List<Object>> rowKeys = new LinkedHashMap<>();
        Map<List<String>, List<Object>> colKeys = new LinkedHashMap<>();
        Map<List<String>, Map<List<String>, Accumulator>> cells = new HashMap<>();
        Map<List<String>, Accumulator> rowTotals = new HashMap<>();
        Map<List<String>, Accumulator> colTotals = new HashMap<>();
        Accumulator grand = new Accumulator(fn);
        for (List<Object> row : rows) {
            List<String> rid = new ArrayList<>();
            List<Object> rkey = new ArrayList<>();
            key(row, rowDims, rid, rkey);
            List<String> cid = new ArrayList<>();
            List<Object> ckey = new ArrayList<>();
            key(row, columnDims, cid, ckey);
            if (!rowKeys.containsKey(rid)) {
                if (rowKeys.size() >= MAX_ROWS) {
                    throw new TooLargeException("Più di " + MAX_ROWS + " righe nella pivot");
                }
                rowKeys.put(rid, rkey);
            }
            if (!colKeys.containsKey(cid)) {
                if (colKeys.size() >= MAX_COLUMNS) {
                    throw new TooLargeException("Più di " + MAX_COLUMNS + " colonne nella pivot");
                }
                colKeys.put(cid, ckey);
            }
            Object v = value < 0 ? Boolean.TRUE : value < row.size() ? row.get(value) : null;
            cells.computeIfAbsent(rid, k -> new HashMap<>()).computeIfAbsent(cid, k -> new Accumulator(fn)).add(v);
            rowTotals.computeIfAbsent(rid, k -> new Accumulator(fn)).add(v);
            colTotals.computeIfAbsent(cid, k -> new Accumulator(fn)).add(v);
            grand.add(v);
        }
        List<List<String>> rids = sorted(rowKeys);
        List<List<String>> cids = sorted(colKeys);
        List<List<Object>> outCells = new ArrayList<>();
        for (List<String> r : rids) {
            List<Object> line = new ArrayList<>();
            Map<List<String>, Accumulator> byCol = cells.getOrDefault(r, Map.of());
            for (List<String> c : cids) {
                Accumulator a = byCol.get(c);
                line.add(a == null ? null : a.result());
            }
            outCells.add(Collections.unmodifiableList(line));
        }
        List<Object> rt = new ArrayList<>();
        rids.forEach(r -> rt.add(rowTotals.get(r).result()));
        List<Object> ct = new ArrayList<>();
        cids.forEach(c -> ct.add(colTotals.get(c).result()));
        return new PivotTable(rids.stream().map(rowKeys::get).toList(), cids.stream().map(colKeys::get).toList(),
                outCells, Collections.unmodifiableList(rt), Collections.unmodifiableList(ct),
                rows.isEmpty() ? null : grand.result());
    }

    /**
     * La pivot dai gruppi calcolati dal database. Ogni riga di {@code cells} ha le chiavi di riga, quelle di
     * colonna e le misure; {@code byRow} le sole chiavi di riga e le misure, {@code byColumn} le sole chiavi di
     * colonna e le misure; {@code grand} le sole misure.
     *
     * @throws TooLargeException se le combinazioni superano i limiti
     */
    static PivotTable fromGroups(List<List<Object>> cells, List<List<Object>> byRow, List<List<Object>> byColumn,
            List<Object> grand, int rowCount, int columnCount, int measure) throws TooLargeException {
        Map<List<String>, List<Object>> rowKeys = new LinkedHashMap<>();
        Map<List<String>, List<Object>> colKeys = new LinkedHashMap<>();
        Map<List<String>, Object> rowTotals = new HashMap<>();
        Map<List<String>, Object> colTotals = new HashMap<>();
        for (List<Object> g : byRow) {
            List<String> id = new ArrayList<>();
            List<Object> key = new ArrayList<>();
            key(g, positions(0, rowCount), id, key);
            rowKeys.put(id, key);
            rowTotals.put(id, g.get(rowCount + measure));
        }
        for (List<Object> g : byColumn) {
            List<String> id = new ArrayList<>();
            List<Object> key = new ArrayList<>();
            key(g, positions(0, columnCount), id, key);
            colKeys.put(id, key);
            colTotals.put(id, g.get(columnCount + measure));
        }
        if (rowKeys.size() > MAX_ROWS || colKeys.size() > MAX_COLUMNS) {
            throw new TooLargeException("Troppe combinazioni nella pivot");
        }
        Map<List<String>, Map<List<String>, Object>> values = new HashMap<>();
        for (List<Object> g : cells) {
            List<String> rid = new ArrayList<>();
            List<String> cid = new ArrayList<>();
            key(g, positions(0, rowCount), rid, new ArrayList<>());
            key(g, positions(rowCount, columnCount), cid, new ArrayList<>());
            values.computeIfAbsent(rid, k -> new HashMap<>()).put(cid, g.get(rowCount + columnCount + measure));
        }
        List<List<String>> rids = sorted(rowKeys);
        List<List<String>> cids = sorted(colKeys);
        List<List<Object>> outCells = new ArrayList<>();
        for (List<String> r : rids) {
            List<Object> line = new ArrayList<>();
            cids.forEach(c -> line.add(values.getOrDefault(r, Map.of()).get(c)));
            outCells.add(Collections.unmodifiableList(line));
        }
        List<Object> rt = new ArrayList<>();
        rids.forEach(r -> rt.add(rowTotals.get(r)));
        List<Object> ct = new ArrayList<>();
        cids.forEach(c -> ct.add(colTotals.get(c)));
        return new PivotTable(rids.stream().map(rowKeys::get).toList(), cids.stream().map(colKeys::get).toList(),
                outCells, Collections.unmodifiableList(rt), Collections.unmodifiableList(ct),
                grand.isEmpty() ? null : grand.get(measure));
    }

    private static List<Integer> positions(int from, int count) {
        return java.util.stream.IntStream.range(from, from + count).boxed().toList();
    }

    /** Un CSV (RFC 4180) da un'intestazione e dalle righe mostrate. */
    static String csv(List<String> header, List<List<Object>> rows) {
        StringBuilder sb = new StringBuilder();
        line(sb, header);
        rows.forEach(r -> line(sb, r.stream().map(PivotTable::text).toList()));
        return sb.toString();
    }

    private static void key(List<Object> row, List<Integer> dims, List<String> id, List<Object> key) {
        for (int d : dims) {
            Object v = d < row.size() ? row.get(d) : null;
            key.add(v);
            id.add(AnalysisValues.identity(v));
        }
    }

    private static List<List<String>> sorted(Map<List<String>, List<Object>> keys) {
        List<List<String>> ids = new ArrayList<>(keys.keySet());
        Comparator<List<Object>> order = (a, b) -> {
            for (int i = 0; i < a.size(); i++) {
                int c = GridValues.compare(a.get(i), b.get(i));
                if (c != 0) {
                    return c;
                }
            }
            return 0;
        };
        ids.sort(Comparator.comparing(keys::get, order));
        return ids;
    }

    /** L'etichetta di una chiave: i valori separati da « / ». Vuota se la chiave non ha colonne. */
    public static String label(List<Object> key) {
        List<String> parts = new ArrayList<>();
        for (Object v : key) {
            parts.add(AnalysisValues.label(v));
        }
        return String.join(" / ", parts);
    }

    /**
     * La pivot in CSV (RFC 4180, virgole, a capo CRLF): una colonna per ogni
     * colonna «righe», una per chiave di colonna e il totale; in fondo la riga
     * dei totali.
     *
     * @param rowNames i nomi delle colonne «righe»
     * @param totalLabel la parola per «Totale»
     * @param valueLabel l'intestazione della colonna dei valori se non ci sono colonne «colonne»
     */
    public String toCsv(List<String> rowNames, String totalLabel, String valueLabel) {
        StringBuilder sb = new StringBuilder();
        List<String> header = new ArrayList<>(rowNames);
        boolean noColumns = columnKeys.size() == 1 && columnKeys.getFirst().isEmpty();
        if (noColumns) {
            header.add(valueLabel);
        } else {
            for (List<Object> c : columnKeys) {
                header.add(label(c));
            }
            header.add(totalLabel);
        }
        line(sb, header);
        // Senza dimensioni di riga la griglia mostra solo i totali, senza etichetta laterale.
        int detailCount = rowNames.isEmpty() ? 0 : rowKeys.size();
        for (int r = 0; r < detailCount; r++) {
            List<String> out = new ArrayList<>();
            for (Object v : rowKeys.get(r)) {
                out.add(v == null ? "" : text(v));
            }
            for (Object v : cells.get(r)) {
                out.add(text(v));
            }
            if (!noColumns) {
                out.add(text(rowTotals.get(r)));
            }
            line(sb, out);
        }
        List<String> totals = new ArrayList<>();
        for (int i = 0; i < rowNames.size(); i++) {
            totals.add(i == 0 ? totalLabel : "");
        }
        for (Object v : columnTotals) {
            totals.add(text(v));
        }
        if (!noColumns) {
            totals.add(text(grandTotal));
        }
        line(sb, totals);
        return sb.toString();
    }

    private static String text(Object v) {
        if (v == null) {
            return "";
        }
        return v instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : GridValues.text(v);
    }

    private static void line(StringBuilder sb, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            String c = cells.get(i);
            if (c.indexOf(',') >= 0 || c.indexOf('"') >= 0 || c.indexOf('\n') >= 0 || c.indexOf('\r') >= 0) {
                sb.append('"').append(c.replace("\"", "\"\"")).append('"');
            } else {
                sb.append(c);
            }
        }
        sb.append("\r\n");
    }
}
