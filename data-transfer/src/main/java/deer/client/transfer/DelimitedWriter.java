package deer.client.transfer;

import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.io.Writer;
import java.util.List;

/**
 * CSV e TSV secondo RFC 4180: righe chiuse da CRLF, campi tra virgolette solo se contengono il
 * delimitatore, una virgoletta o un a capo, virgolette interne raddoppiate.
 */
final class DelimitedWriter extends TextRowWriter {

    private final char delimiter;
    /** La riga in preparazione: al file arriva intera, con una scrittura sola. */
    private final StringBuilder line = new StringBuilder(256);
    private char[] chars = new char[256];

    DelimitedWriter(Writer out, ExportOptions options, char delimiter) {
        super(out, options);
        this.delimiter = delimiter;
    }

    @Override
    void writeStart() throws IOException {
        if (options.bom() && options.charset().name().startsWith("UTF")) {
            out.write('﻿');
        }
        if (options.header()) {
            for (int i = 0; i < columns.size(); i++) {
                ColumnInfo c = columns.get(i);
                field(i, c.label() == null ? "" : c.label());
            }
            endLine();
        }
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            field(i, text(values.get(i)));
        }
        endLine();
    }

    private void field(int index, String value) {
        if (index > 0) {
            line.append(delimiter);
        }
        line.append(quote(value, delimiter));
    }

    private void endLine() throws IOException {
        if (line.isEmpty()) {
            // Una colonna sola senza testo: una riga bianca chi legge la salta, e la riga andrebbe persa.
            line.append("\"\"");
        }
        line.append("\r\n");
        int length = line.length();
        if (chars.length < length) {
            chars = new char[Math.max(length, chars.length * 2)];
        }
        line.getChars(0, length, chars, 0);
        line.setLength(0);
        out.write(chars, 0, length);
    }

    /**
     * Racchiude un campo tra virgolette se serve.
     *
     * @param s il campo
     * @param delimiter il separatore dei campi
     * @return il campo pronto da scrivere
     */
    static String quote(String s, char delimiter) {
        if (s.indexOf(delimiter) >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
