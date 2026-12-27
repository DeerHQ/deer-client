package deer.client.app.notebook;

import deer.client.app.grid.GridValues;
import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Il risultato di una cella SQL: la data, il numero di righe lette e le
 * righe come testo. Il limite «Righe salvate» non si applica qui ma a ciò che
 * va nel file ({@link NotebookFile#normalize}). I valori delle
 * colonne sensibili diventano {@link Masking#MASK}: un notebook si
 * condivide, e quello che il mascheramento nasconde nella griglia non va
 * scritto in chiaro in un file. Si maschera con la regola più prudente
 * ({@link Masking#isSensitiveAnyTable}): basta che un modello valga per il
 * nome della colonna.
 */
public final class NotebookResults {
    /** Lunghezza massima di un valore salvato: oltre si tronca con «…». */
    public static final int MAX_VALUE_LENGTH = 2_000;
    private static final String ELLIPSIS = "…";

    private NotebookResults() {}

    /** Quali colonne mascherare per la connessione, nell'ordine delle colonne. */
    public static boolean[] mask(ConnectionProfile profile, List<ColumnInfo> columns) {
        boolean[] mask = new boolean[columns.size()];
        for (int i = 0; i < mask.length; i++) {
            ColumnInfo c = columns.get(i);
            mask[i] = Masking.isSensitive(profile, c.sourceTable(), c.label())
                    || Masking.isSensitiveAnyTable(profile, c.label());
        }
        return mask;
    }

    /**
     * Il risultato di una query, con tutte le righe lette: le usano la griglia e i grafici.
     *
     * @param columns le colonne
     * @param rows le righe lette (valori veri)
     * @param moreRows vero se il risultato aveva altre righe
     * @param mask le colonne da mascherare ({@link #mask})
     * @param at quando la cella è stata eseguita
     */
    public static Notebook.Result rows(List<ColumnInfo> columns, List<List<Object>> rows, boolean moreRows,
            boolean[] mask, Instant at) {
        List<Notebook.Column> cols = new ArrayList<>();
        List<String> masked = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo c = columns.get(i);
            cols.add(new Notebook.Column(c.label(), c.typeName() == null ? "" : c.typeName(), c.jdbcType()));
            if (i < mask.length && mask[i]) {
                masked.add(c.label());
            }
        }
        List<List<String>> saved = new ArrayList<>();
        for (List<Object> row : rows) {
            List<String> out = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                Object v = row.get(i);
                if (v == null) {
                    out.add(null);
                } else if (i < mask.length && mask[i]) {
                    out.add(Masking.MASK);
                } else {
                    out.add(clip(GridValues.text(v)));
                }
            }
            saved.add(out);
        }
        return new Notebook.Result(stamp(at), rows.size(), moreRows, null, null, cols, masked, saved);
    }

    /** Il risultato di un'istruzione che modifica: quante righe ha toccato. */
    public static Notebook.Result update(long count, Instant at) {
        return new Notebook.Result(stamp(at), 0, false, count, null, List.of(), List.of(), List.of());
    }

    /** Il risultato di una cella in errore: il messaggio, senza righe. */
    public static Notebook.Result error(String message, Instant at) {
        return new Notebook.Result(stamp(at), 0, false, null, message == null ? "" : message, List.of(), List.of(),
                List.of());
    }

    /** L'istante in ISO-8601, al secondo. */
    static String stamp(Instant at) {
        return at.truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static String clip(String s) {
        return s.length() <= MAX_VALUE_LENGTH ? s : s.substring(0, MAX_VALUE_LENGTH) + ELLIPSIS;
    }

    /** Nei file .deernb, anche quelli già scritti, solo le anteprime hanno i puntini oltre il limite. */
    static boolean isPreview(String saved) {
        return saved.length() == MAX_VALUE_LENGTH + ELLIPSIS.length() && saved.endsWith(ELLIPSIS);
    }

    /** Le colonne del risultato salvato come {@link ColumnInfo}, per la griglia e i grafici. */
    public static List<ColumnInfo> columns(Notebook.Result result) {
        return result.columns().stream().map(c -> new ColumnInfo(c.name(), c.type(), c.jdbcType())).toList();
    }

    /** Le righe salvate come valori, per i grafici: i testi, con {@code null} per {@code NULL}. */
    public static List<List<Object>> values(Notebook.Result result) {
        List<List<Object>> out = new ArrayList<>(result.rows().size());
        for (List<String> r : result.rows()) {
            out.add(new ArrayList<>(r));
        }
        return out;
    }
}
