package deer.client.transfer;

import deer.client.db.ColumnInfo;
import deer.client.db.IdentityInsert;
import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Le istruzioni {@code INSERT} senza le colonne che calcola il database ({@link ComputedColumns}): le righe si
 * possono ricaricare. Se non si sa quali sono, o se non ne resterebbe nessuna, le scrive tutte e un commento in
 * testa al file lo dice. Se resta una chiave identity, gli {@code INSERT} chiedono di scriverla.
 */
final class WritableColumnsWriter implements RowWriter {
    private final Writer out;
    private final ExportOptions options;
    private SqlInsertWriter inserts;
    /** Gli indici delle colonne da scrivere; {@code null} per tutte. */
    private int[] kept;
    /** Come si scrive la chiave identity; {@code null} se non ce n'è una. */
    private IdentityInsert identity;
    private boolean empty = true;
    private int width;

    WritableColumnsWriter(Writer out, ExportOptions options) {
        this.out = out;
        this.options = options;
    }

    @Override
    public void start(List<ColumnInfo> columns) throws IOException {
        if (inserts != null) {
            throw new IllegalStateException("l'export è già cominciato");
        }
        Optional<Set<Integer>> computed = options.computedColumns().in(columns);
        width = columns.size();
        int[] writable = java.util.stream.IntStream.range(0, width)
                .filter(i -> computed.isEmpty() || !computed.get().contains(i)).toArray();
        boolean some = writable.length > 0 && writable.length < width;
        if (computed.isEmpty() || writable.length == 0 && width > 0) {
            out.write(options.computedColumns().comment());
        }
        out.write(options.computedColumns().refused(columns));
        identity = options.computedColumns().identityIn(columns).isEmpty() ? null
                : options.computedColumns().identityInsert();
        // Senza l'elenco delle colonne i valori rimasti andrebbero in quelle sbagliate; SQL Server lo vuole
        // anche per scrivere una chiave identity.
        inserts = new SqlInsertWriter(out, some || identity == IdentityInsert.SWITCHED
                ? options.withHeader(true) : options, identity == null ? "" : identity.clause());
        kept = some ? writable : null;
        inserts.start(some ? pick(columns) : columns);
    }

    @Override
    public void row(List<Object> values) throws IOException {
        SqlInsertWriter writer = started();
        if (empty && identity != null) {
            out.write(identity.before(table()));
        }
        empty = false;
        // Con un numero di valori sbagliato l'errore lo dà lo scrittore.
        writer.row(kept == null || values.size() != width ? values : pick(values));
    }

    @Override
    public void end() throws IOException {
        started().end();
        if (!empty && identity != null) {
            out.write(identity.after(table()));
            out.flush();
        }
    }

    @Override
    public void close() throws IOException {
        out.close();
    }

    private String table() {
        return options.quoteIdentifier().apply(options.tableName());
    }

    private SqlInsertWriter started() {
        if (inserts == null) {
            throw new IllegalStateException("l'export non è in corso");
        }
        return inserts;
    }

    private <T> List<T> pick(List<T> all) {
        List<T> some = new ArrayList<>(kept.length);
        for (int i : kept) {
            some.add(all.get(i));
        }
        return some;
    }
}
