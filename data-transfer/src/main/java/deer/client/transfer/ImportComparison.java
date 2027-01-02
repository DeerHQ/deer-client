package deer.client.transfer;

import deer.client.core.Explanation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * La prova di un'importazione: confronta per chiave le righe del file con quelle della tabella e dice quali
 * sono nuove, cambiate, uguali e scartate. Non scrive niente. Si usa in due passi: prima tutte le righe del
 * file ({@link #add} e {@link #reject}), poi tutte quelle della tabella ({@link #existing}).
 */
public final class ImportComparison {

    /** Oltre, le righe da tenere in memoria sono troppe. */
    public static final int MAX_ROWS = 200_000;

    /** Una riga scartata: dov'è nel file, i campi come sono scritti e il motivo. */
    public record Rejected(long line, List<String> fields, Explanation reason) {}

    /** Un valore che cambia. */
    public record Change(long line, String key, String column, Object before, Object after) {}

    /** Una riga da aggiornare: la chiave e le sole colonne cambiate. */
    public record Update(Map<String, Object> key, Map<String, Object> values) {}

    /** L'esito: i quattro conteggi, ciò che si scriverebbe e le righe scartate. */
    public record Result(long added, long changed, long unchanged, List<List<Object>> inserts, List<Update> updates,
            List<Change> changes, List<Rejected> rejected, List<String> repeatedKeys) {}

    private static final class Row {
        private final long line;
        private final List<String> fields;
        private final List<Object> values;
        private List<Object> found;
        private int matches;

        private Row(long line, List<String> fields, List<Object> values) {
            this.line = line;
            this.fields = fields;
            this.values = values;
        }
    }

    private final List<String> columns;
    private final List<ImportType> types;
    private final Set<Integer> padded;
    private final int[] key;
    private final ImportMode mode;
    private final Map<List<String>, Row> byKey = new LinkedHashMap<>();
    private final List<Row> keyless = new ArrayList<>();
    private final Set<List<String>> repeated = new LinkedHashSet<>();
    private final List<Rejected> rejected = new ArrayList<>();
    private int rows;

    /**
     * @param columns le colonne scritte, nell'ordine dei valori
     * @param types il tipo di ogni colonna
     * @param keyColumns la chiave, tra le colonne; vuota solo con {@link ImportMode#INSERT}
     * @param padded le colonne a lunghezza fissa, dove gli spazi in coda non contano
     * @throws IllegalArgumentException se una colonna della chiave non è tra quelle scritte
     */
    public ImportComparison(List<String> columns, List<ImportType> types, List<String> keyColumns,
            Set<Integer> padded, ImportMode mode) {
        this.columns = List.copyOf(columns);
        this.types = List.copyOf(types);
        this.padded = Set.copyOf(padded);
        this.mode = mode;
        this.key = keyColumns.stream().mapToInt(this.columns::indexOf).toArray();
        for (int k : key) {
            if (k < 0) {
                throw new IllegalArgumentException("colonna della chiave non abbinata");
            }
        }
    }

    /** Una riga del file, già convertita. Chiave vuota o ripetuta: la riga è scartata. */
    public void add(long line, List<String> fields, List<Object> values) {
        count();
        Row row = new Row(line, fields, values);
        if (key.length == 0) {
            keyless.add(row);
            return;
        }
        for (int k : key) {
            if (values.get(k) == null) {
                discard(line, fields, Explanation.of(TransferProblem.EMPTY_KEY, columns.get(k)));
                return;
            }
        }
        List<String> id = id(values);
        if (repeated.contains(id)) {
            discard(line, fields, Explanation.of(TransferProblem.REPEATED_KEY, String.join(", ", id)));
            return;
        }
        Row first = byKey.put(id, row);
        if (first != null) {
            // Nessuna delle due vale più dell'altra: si scartano entrambe.
            byKey.remove(id);
            repeated.add(id);
            Explanation why = Explanation.of(TransferProblem.REPEATED_KEY, String.join(", ", id));
            discard(first.line, first.fields, why);
            discard(line, fields, why);
        }
    }

    /** Una riga del file che non si è convertita. */
    public void reject(long line, List<String> fields, Explanation reason) {
        count();
        discard(line, fields, reason);
    }

    private void discard(long line, List<String> fields, Explanation reason) {
        rejected.add(new Rejected(line, fields, reason));
    }

    private void count() {
        if (++rows > MAX_ROWS) {
            throw new IllegalStateException(Integer.toString(MAX_ROWS));
        }
    }

    /** Una riga della tabella, con le stesse colonne nello stesso ordine. */
    public void existing(List<Object> values) {
        if (key.length == 0) {
            return;
        }
        Row row = byKey.get(id(values));
        if (row != null) {
            row.found = values;
            row.matches++;
        }
    }

    /** L'esito, dopo tutte le righe della tabella. */
    public Result result() {
        long added = 0;
        long changed = 0;
        long unchanged = 0;
        List<List<Object>> inserts = new ArrayList<>();
        List<Update> updates = new ArrayList<>();
        List<Change> changes = new ArrayList<>();
        List<Rejected> out = new ArrayList<>(rejected);
        List<Row> all = new ArrayList<>(keyless);
        all.addAll(byKey.values());
        for (Row row : all) {
            if (row.matches == 0) {
                added++;
                if (mode.inserts()) {
                    inserts.add(row.values);
                }
                continue;
            }
            String id = String.join(", ", id(row.values));
            if (row.matches > 1) {
                out.add(new Rejected(row.line, row.fields, Explanation.of(TransferProblem.AMBIGUOUS_KEY, id)));
                continue;
            }
            if (mode == ImportMode.INSERT) {
                out.add(new Rejected(row.line, row.fields, Explanation.of(TransferProblem.ALREADY_PRESENT, id)));
                continue;
            }
            Map<String, Object> differing = new LinkedHashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                if (!canonical(row.found.get(i), i).equals(canonical(row.values.get(i), i))) {
                    differing.put(columns.get(i), row.values.get(i));
                    changes.add(new Change(row.line, id, columns.get(i), row.found.get(i), row.values.get(i)));
                }
            }
            if (differing.isEmpty()) {
                unchanged++;
                continue;
            }
            changed++;
            if (mode.updates()) {
                Map<String, Object> where = new LinkedHashMap<>();
                for (int k : key) {
                    where.put(columns.get(k), row.values.get(k));
                }
                updates.add(new Update(where, differing));
            }
        }
        out.sort(java.util.Comparator.comparingLong(Rejected::line));
        return new Result(added, changed, unchanged, inserts, updates, changes, out,
                repeated.stream().map(k -> String.join(", ", k)).toList());
    }

    private List<String> id(List<Object> values) {
        List<String> out = new ArrayList<>(key.length);
        for (int k : key) {
            out.add(canonical(values.get(k), k));
        }
        return out;
    }

    /** Lo stesso valore scritto allo stesso modo, che venga dal file o dal database. */
    private String canonical(Object value, int column) {
        if (value == null) {
            return "\u0000";
        }
        if (value instanceof byte[] b) {
            return HexFormat.of().formatHex(b);
        }
        String text = value.toString();
        try {
            return switch (types.get(column)) {
                case INTEGER, DECIMAL -> new BigDecimal(value instanceof Boolean b ? (b ? "1" : "0")
                        : text.strip().replace(',', '.')).stripTrailingZeros().toPlainString();
                case BOOLEAN -> Boolean.TRUE.equals(ImportType.BOOLEAN.parse(text)) ? "1" : "0";
                case DATE -> text.length() > 10 && text.substring(10).matches("[ T]00:00(:00(\\.0+)?)?")
                        ? text.substring(0, 10) : String.valueOf(ImportType.DATE.parse(text));
                case TIMESTAMP -> String.valueOf(ImportType.TIMESTAMP.parse(
                        text.length() == 10 ? text + " 00:00" : text));
                case ARRAY, TEXT -> padded.contains(column) ? text.stripTrailing() : text;
            };
        } catch (IllegalArgumentException e) {
            return text;
        }
    }
}
