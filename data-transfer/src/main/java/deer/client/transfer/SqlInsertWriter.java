package deer.client.transfer;

import deer.client.db.ColumnInfo;
import deer.client.db.LongBinaries;
import java.io.IOException;
import java.io.Writer;
import java.util.List;

/**
 * Istruzioni {@code INSERT} in SQL standard: stringhe tra apici con gli apici raddoppiati,
 * numeri così come sono, {@code NULL}, date come stringhe ISO 8601,
 * byte con {@link ExportOptions#binaryLiteral()} e booleani con {@link ExportOptions#booleanLiteral()}. In memoria resta al più una riga.
 */
final class SqlInsertWriter extends TextRowWriter {

    /**
     * Caratteri dopo i quali un'istruzione si chiude anche con meno righe di {@code batchSize}: con binari o
     * testi grandi cento righe insieme non passerebbero dal server (SQLite si ferma a un milione di byte).
     */
    static final int MAX_LENGTH = 1 << 19;

    /** La prima riga dell'istruzione aperta, finché è sola: le altre vanno subito nel file. */
    private String first;
    private int rows;
    private long length;
    private String prefix = "";
    private final String beforeValues;

    /** @param beforeValues ciò che va prima di {@code VALUES}, con lo spazio davanti; vuoto se niente */
    SqlInsertWriter(Writer out, ExportOptions options, String beforeValues) {
        super(out, options);
        this.beforeValues = beforeValues;
    }

    @Override
    void writeStart() throws IOException {
        StringBuilder b = new StringBuilder("INSERT INTO ").append(options.quoteIdentifier().apply(options.tableName()));
        if (options.header()) {
            b.append(" (");
            List<String> labels = uniqueLabels(options.caseSensitiveNames());
            for (int i = 0; i < labels.size(); i++) {
                b.append(i > 0 ? ", " : "").append(options.quoteIdentifier().apply(labels.get(i)));
            }
            b.append(')');
        }
        prefix = b.append(beforeValues).append(" VALUES").toString();
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        LongBinaries.Statement binaries = new LongBinaries.Statement(options.longBinaries(), options.binaryLiteral());
        StringBuilder b = new StringBuilder("(");
        for (int i = 0; i < values.size(); i++) {
            b.append(i > 0 ? ", " : "").append(literal(values.get(i), columns.get(i), binaries));
        }
        String row = b.append(')').toString();
        if (binaries.isBlock()) {
            endStatement();
            out.write(binaries.script(prefix + " " + row));
            out.write('\n');
            return;
        }
        if (rows == 1) {
            // Solo adesso si sa che l'istruzione ha più righe.
            out.write(prefix + "\n  ");
            out.write(first);
            first = null;
        }
        if (rows == 0) {
            first = row;
        } else {
            out.write(",\n  ");
            out.write(row);
        }
        rows++;
        length += row.length();
        if (rows >= options.batchSize() || length >= MAX_LENGTH) {
            endStatement();
        }
    }

    @Override
    void writeEnd() throws IOException {
        endStatement();
        super.writeEnd();
    }

    private void endStatement() throws IOException {
        if (rows == 1) {
            out.write(prefix + " ");
            out.write(first);
        }
        if (rows > 0) {
            out.write(";\n");
        }
        first = null;
        rows = 0;
        length = 0;
    }

    private String literal(Object v, ColumnInfo column, LongBinaries.Statement binaries) {
        return switch (Values.kind(v)) {
            case NULL -> "NULL";
            case NUMBER -> Values.number((Number) v);
            case BOOLEAN -> options.booleanLiteral().apply((Boolean) v);
            case BINARY -> binaries.literal((byte[]) v);
            case TEMPORAL, TEXT -> options.stringLiteral().apply(Values.text(v, options.dateFormat()), column);
        };
    }
}
