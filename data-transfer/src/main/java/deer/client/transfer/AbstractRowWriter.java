package deer.client.transfer;

import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.util.List;

/** Controlla l'ordine delle chiamate e il numero dei valori; i formati scrivono e basta. */
abstract class AbstractRowWriter implements RowWriter {

    private enum State {
        NEW,
        STARTED,
        ENDED
    }

    protected final ExportOptions options;
    protected List<ColumnInfo> columns = List.of();
    private State state = State.NEW;

    AbstractRowWriter(ExportOptions options) {
        this.options = options;
    }

    @Override
    public final void start(List<ColumnInfo> columns) throws IOException {
        if (state != State.NEW) {
            throw new IllegalStateException("l'export è già cominciato");
        }
        this.columns = List.copyOf(columns);
        state = State.STARTED;
        writeStart();
    }

    @Override
    public final void row(List<Object> values) throws IOException {
        if (state != State.STARTED) {
            throw new IllegalStateException("l'export non è in corso");
        }
        if (values.size() != columns.size()) {
            throw new IllegalArgumentException(
                    "la riga ha " + values.size() + " valori, le colonne sono " + columns.size());
        }
        writeRow(values);
    }

    @Override
    public final void end() throws IOException {
        if (state != State.STARTED) {
            throw new IllegalStateException("l'export non è in corso");
        }
        state = State.ENDED;
        writeEnd();
    }

    abstract void writeStart() throws IOException;

    abstract void writeRow(List<Object> values) throws IOException;

    abstract void writeEnd() throws IOException;

    /** Nomi delle colonne resi unici: un secondo {@code id} diventa {@code id_2}. */
    final List<String> uniqueLabels() {
        return uniqueLabels(true);
    }

    /**
     * @param caseSensitive falso se due nomi che differiscono solo per le maiuscole sono la stessa colonna:
     *     dopo {@code id}, anche {@code ID} prende un suffisso
     */
    final List<String> uniqueLabels(boolean caseSensitive) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.List<String> out = new java.util.ArrayList<>(columns.size());
        for (ColumnInfo c : columns) {
            String base = c.label() == null || c.label().isEmpty() ? "colonna" : c.label();
            String name = base;
            for (int n = 2; !seen.add(caseSensitive ? name : name.toLowerCase(java.util.Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            out.add(name);
        }
        return out;
    }
}
