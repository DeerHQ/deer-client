package deer.client.app.features;

import deer.client.app.widgets.ValueFormats;
import deer.client.db.ColumnInfo;
import java.util.List;
import java.util.Locale;

/** Le operazioni sulle righe delle sessioni che non dipendono dall'interfaccia. */
public final class SessionRows {
    /** I nomi delle colonne che di solito contengono il testo della query, in ordine di preferenza. */
    static final List<String> QUERY_COLUMNS = List.of("query", "sql_text", "sql", "current_query", "info",
            "statement", "sql_fulltext", "command_text", "text");

    private SessionRows() {}

    /** La posizione della colonna con questo nome, senza distinguere maiuscole; -1 se non c'è. */
    public static int indexOf(List<ColumnInfo> columns, String name) {
        if (name == null) {
            return -1;
        }
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).label().equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    /** La colonna che contiene probabilmente il testo della query; -1 se nessuna. */
    public static int queryColumn(List<ColumnInfo> columns) {
        for (String name : QUERY_COLUMNS) {
            int i = indexOf(columns, name);
            if (i >= 0) {
                return i;
            }
        }
        return -1;
    }

    /** Le righe che contengono il testo in una cella qualsiasi, senza distinguere maiuscole. */
    public static List<List<Object>> filter(List<List<Object>> rows, String text) {
        String f = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        if (f.isEmpty()) {
            return rows;
        }
        return rows.stream().filter(r -> r.stream().anyMatch(v -> v != null
                && ValueFormats.toText(v).toLowerCase(Locale.ROOT).contains(f))).toList();
    }

    /** Il valore di una cella come testo; vuoto per NULL o fuori dalla riga. */
    public static String cell(List<Object> row, int index) {
        if (index < 0 || index >= row.size() || row.get(index) == null) {
            return "";
        }
        return ValueFormats.toText(row.get(index));
    }

    /**
     * Il dettaglio di una sessione: il testo della query, se c'è una colonna
     * che lo contiene, poi ogni colonna come {@code nome: valore}.
     */
    public static String detail(List<ColumnInfo> columns, List<Object> row) {
        StringBuilder sb = new StringBuilder();
        int q = queryColumn(columns);
        String query = cell(row, q);
        if (!query.isBlank()) {
            sb.append(query.strip()).append("\n\n");
        }
        for (int i = 0; i < columns.size(); i++) {
            if (i == q) {
                continue;
            }
            Object v = i < row.size() ? row.get(i) : null;
            sb.append("-- ").append(columns.get(i).label()).append(": ")
                    .append(v == null ? "NULL" : ValueFormats.cellText(v, 500)).append('\n');
        }
        return sb.toString();
    }
}
