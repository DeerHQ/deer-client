package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.grid.GridValues;
import deer.client.app.shell.ResultSnapshots;
import deer.client.db.ColumnInfo;
import deer.client.engine.ValueFormatter;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Le righe caricate di una griglia com'erano in un momento, da leggere fuori dal
 * thread JavaFX: prenderle costa un riferimento per riga, e i valori come
 * li vede chi esporta si calcolano poi, una riga alla volta. Le righe lette e le
 * modifiche fatte dopo non entrano.
 */
public final class LoadedRows {
    private final List<ColumnInfo> columns;
    private final List<List<Object>> rows;
    /**
     * Le modifiche non salvate, per identità della riga: colonna e testo nuovo, {@code null} per NULL o
     * {@link deer.client.engine.DataEditor#DEFAULT_MARKER}.
     */
    private final Map<List<Object>, Map<Integer, Object>> edits;
    private final boolean simulated;
    private final boolean saved;

    /**
     * Sul thread JavaFX.
     *
     * @param rows le righe mostrate, nel loro ordine; la griglia non le cambia, le sostituisce
     * @param edits le modifiche non salvate, per identità della riga
     * @param simulated vero per un risultato simulato: una colonna in più lo dice in ogni riga
     */
    LoadedRows(List<ColumnInfo> columns, List<List<Object>> rows, Map<List<Object>, Map<Integer, Object>> edits,
            boolean simulated) {
        this(columns, rows, edits, simulated, false);
    }

    /**
     * Come sopra.
     *
     * @param saved vero per il risultato salvato di una sessione precedente, che ha valori più corti
     */
    LoadedRows(List<ColumnInfo> columns, List<List<Object>> rows, Map<List<Object>, Map<Integer, Object>> edits,
            boolean simulated, boolean saved) {
        this.columns = List.copyOf(columns);
        this.rows = new ArrayList<>(rows);
        this.edits = new IdentityHashMap<>();
        edits.forEach((row, changed) -> this.edits.put(row, new HashMap<>(changed)));
        this.simulated = simulated;
        this.saved = saved;
    }

    /** Le colonne da esportare. */
    public List<ColumnInfo> columns() {
        return simulated ? marked(columns) : columns;
    }

    /** Quante righe ci sono. */
    public int size() {
        return rows.size();
    }

    /** Vero se il risultato era simulato. */
    public boolean isSimulated() {
        return simulated;
    }

    /** La riga {@code index} con le modifiche dell'utente, un valore per colonna di {@link #columns()}. */
    public List<Object> row(int index) {
        List<Object> row = rows.get(index);
        Map<Integer, Object> changed = edits.getOrDefault(row, Map.of());
        List<Object> out = new ArrayList<>(columns.size() + 1);
        if (simulated) {
            out.add(Boolean.TRUE);
        }
        for (int i = 0; i < columns.size(); i++) {
            out.add(whole(changed.containsKey(i) ? written(changed.get(i)) : i < row.size() ? row.get(i) : null, columns.get(i)));
        }
        return out;
    }

    /** Una modifica come testo: chi esporta legge {@code [DEFAULT]} come lo mostra la cella. */
    private static Object written(Object edit) {
        return edit == null ? null : edit.toString();
    }

    /** Un binario letto o scritto per intero come {@code byte[]}, da esportare come tale; il resto com'è. */
    private static Object whole(Object value, ColumnInfo column) {
        if (value instanceof ValueFormatter.Binary b && b.length() == b.head().length) {
            return b.head();
        }
        if (value instanceof String s && GridValues.isBinaryType(column.jdbcType())
                && (s.startsWith("0x") || s.startsWith("0X"))) {
            try {
                return HexFormat.of().parseHex(s, 2, s.length());
            } catch (IllegalArgumentException e) {
                // Testo scritto a mano che non è esadecimale: resta testo.
                return s;
            }
        }
        return value;
    }

    /**
     * Si ferma se di un valore c'è solo l'anteprima o la dimensione: nel file sembrerebbe quello vero.
     */
    private void requireWhole() throws IOException {
        for (int r = 0; r < rows.size(); r++) {
            List<Object> row = rows.get(r);
            Map<Integer, Object> changed = edits.getOrDefault(row, Map.of());
            for (int i = 0; i < columns.size() && i < row.size(); i++) {
                if (partial(row.get(i), saved) && !changed.containsKey(i)) {
                    throw new IOException(partialMessage(columns.get(i), r));
                }
            }
        }
    }

    /** Vero se di un valore letto c'è solo una parte; {@code saved} se viene da un risultato salvato. */
    static boolean partial(Object value, boolean saved) {
        return ValueFormatter.isPreview(value) || saved && ResultSnapshots.isShortened(value);
    }

    /** Dice quale valore manca e dove trovarlo intero; {@code row} conta da zero. */
    static String partialMessage(ColumnInfo column, int row) {
        return I18n.t("results.partialValue", column.label(), row + 1);
    }

    /**
     * Scrive tutte le righe e completa il file; lo scrittore lo chiude chi lo ha aperto.
     *
     * @param cancelled vero quando chi l'ha chiesto ci ripensa: si ferma con una {@link CancellationException}
     * @return le righe scritte
     * @throws IOException anche prima di scrivere, se un valore non è caricato per intero
     */
    public int writeTo(RowWriter writer, BooleanSupplier cancelled) throws IOException {
        requireWhole();
        writer.start(columns());
        for (int i = 0; i < rows.size(); i++) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            writer.row(row(i));
        }
        writer.end();
        return rows.size();
    }

    private static List<ColumnInfo> marked(List<ColumnInfo> columns) {
        List<ColumnInfo> out = new ArrayList<>(columns.size() + 1);
        out.add(new ColumnInfo("simulato", "BOOLEAN", Types.BOOLEAN));
        out.addAll(columns);
        return Collections.unmodifiableList(out);
    }
}
