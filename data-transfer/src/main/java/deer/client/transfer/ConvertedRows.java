package deer.client.transfer;

import deer.client.core.Explanation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Le righe di un file (CSV, Excel, JSON) convertite nei valori da inserire, lette una alla volta. Una riga con un
 * campo che non si converte non esce: diventa un {@link ConversionError} per ogni campo sbagliato.
 * Un campo che manca perché la riga è corta vale NULL; i campi in più si ignorano.
 *
 * <p>Un errore di lettura del file esce da {@link #hasNext()} e {@link #next()} come
 * {@link UncheckedIOException}.
 */
public final class ConvertedRows implements Iterator<List<Object>> {

    /** Quanti errori si conservano in {@link #errors()}; oltre si contano soltanto. */
    public static final int MAX_KEPT_ERRORS = 1000;

    private final RecordReader reader;
    private final List<Integer> sources;
    private final List<ImportType> types;
    private final List<String> names;
    private final ImportOptions options;
    private final List<ConversionError> errors = new ArrayList<>();
    private long errorCount;
    private long rejectedRows;
    private long convertedRows;
    private List<Object> nextRow;
    private boolean done;
    private List<String> lastFields;
    private java.util.function.Consumer<ImportComparison.Rejected> rejected = r -> { };

    ConvertedRows(RecordReader reader, List<Integer> sources, List<ImportType> types, List<String> names,
            ImportOptions options) {
        this.reader = reader;
        this.sources = List.copyOf(sources);
        this.types = List.copyOf(types);
        this.names = List.copyOf(names);
        this.options = options;
    }

    /** Chi riceve ogni riga scartata, con il primo motivo; da chiamare prima di leggere. */
    public void onRejected(java.util.function.Consumer<ImportComparison.Rejected> listener) {
        this.rejected = listener;
    }

    /** I campi, com'erano scritti, dell'ultima riga uscita da {@link #next()}. */
    public List<String> fields() {
        return lastFields;
    }

    /** La riga del file dell'ultima riga uscita da {@link #next()}. */
    public long line() {
        return reader.lineNumber();
    }

    @Override
    public boolean hasNext() {
        while (nextRow == null && !done) {
            List<String> fields;
            try {
                fields = reader.next();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (fields == null) {
                done = true;
            } else {
                lastFields = fields;
                nextRow = convert(fields);
            }
        }
        return nextRow != null;
    }

    @Override
    public List<Object> next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        List<Object> row = nextRow;
        nextRow = null;
        convertedRows++;
        return row;
    }

    private List<Object> convert(List<String> fields) {
        List<Object> row = new ArrayList<>(sources.size());
        boolean ok = true;
        Explanation first = null;
        for (int i = 0; i < sources.size(); i++) {
            int s = sources.get(i);
            String text = s < fields.size() ? fields.get(s) : null;
            if (text == null) {
                row.add(null);
                continue;
            }
            ImportType type = types.get(i);
            if (type == ImportType.TEXT) {
                String value = options.trimText() ? text.strip() : text;
                row.add(value.isEmpty() && options.emptyAsNull() ? null : value);
                continue;
            }
            try {
                row.add(type.parse(text));
            } catch (IllegalArgumentException e) {
                ok = false;
                errorCount++;
                if (first == null) {
                    first = Explanation.of(TransferProblem.CELL, reader.lineNumber(), names.get(i),
                            Explanation.of(type.mismatch()));
                }
                if (errors.size() < MAX_KEPT_ERRORS) {
                    String shown = text.length() > 100 ? text.substring(0, 100) + "…" : text;
                    errors.add(new ConversionError(reader.lineNumber(), names.get(i), shown,
                            Explanation.of(type.mismatch())));
                }
            }
        }
        if (!ok) {
            rejectedRows++;
            rejected.accept(new ImportComparison.Rejected(reader.lineNumber(), fields, first));
            return null;
        }
        return java.util.Collections.unmodifiableList(row);
    }

    /**
     * Le colonne di destinazione, nell'ordine dei valori di ogni riga.
     *
     * @return i nomi delle colonne
     */
    public List<String> columns() {
        return names;
    }

    /**
     * I primi {@value #MAX_KEPT_ERRORS} errori di conversione.
     *
     * @return gli errori, in ordine di riga
     */
    public List<ConversionError> errors() {
        return List.copyOf(errors);
    }

    /**
     * Quanti campi non si sono convertiti, anche oltre quelli conservati.
     *
     * @return il numero di errori
     */
    public long errorCount() {
        return errorCount;
    }

    /**
     * Quante righe sono state scartate per un errore di conversione.
     *
     * @return il numero di righe scartate
     */
    public long rejectedRows() {
        return rejectedRows;
    }

    /**
     * Quante righe convertite sono uscite da {@link #next()}.
     *
     * @return il numero di righe
     */
    public long convertedRows() {
        return convertedRows;
    }
}
