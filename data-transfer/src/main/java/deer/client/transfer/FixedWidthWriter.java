package deer.client.transfer;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/**
 * Testo a colonne fisse: ogni colonna larga quanto il suo valore più lungo,
 * separata dalla successiva da due spazi, con l'intestazione sottolineata da
 * trattini. I numeri si allineano a destra, il resto a sinistra; a capo e
 * tabulazioni dentro un valore diventano spazi.
 *
 * <p>La larghezza si conosce solo alla fine: le righe passano da un file
 * temporaneo, così l'export resta in streaming anche per risultati grandi. Il
 * file temporaneo si cancella alla fine e alla chiusura.
 */
final class FixedWidthWriter extends TextRowWriter {
    private static final String GAP = "  ";

    private Path spool;
    private BufferedWriter spoolOut;
    private int[] widths;
    private boolean[] right;

    FixedWidthWriter(Writer out, ExportOptions options) {
        super(out, options);
    }

    @Override
    void writeStart() throws IOException {
        spool = Files.createTempFile("deer-txt", ".tmp");
        spoolOut = Files.newBufferedWriter(spool, StandardCharsets.UTF_8);
        widths = new int[columns.size()];
        right = new boolean[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            right[i] = numeric(columns.get(i).jdbcType());
            if (options.header()) {
                widths[i] = length(flat(columns.get(i).label() == null ? "" : columns.get(i).label()));
            }
        }
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            String cell = flat(text(values.get(i)));
            widths[i] = Math.max(widths[i], length(cell));
            if (i > 0) {
                line.append('\t');
            }
            line.append(cell);
        }
        spoolOut.write(line.append('\n').toString());
    }

    @Override
    void writeEnd() throws IOException {
        spoolOut.close();
        if (options.header()) {
            List<String> head = new ArrayList<>();
            for (var c : columns) {
                head.add(flat(c.label() == null ? "" : c.label()));
            }
            out.write(line(head, right));
            StringBuilder rule = new StringBuilder();
            for (int i = 0; i < widths.length; i++) {
                if (i > 0) {
                    rule.append(GAP);
                }
                rule.append("-".repeat(Math.max(1, widths[i])));
            }
            out.write(rule.append('\n').toString());
        }
        try (BufferedReader in = Files.newBufferedReader(spool, StandardCharsets.UTF_8)) {
            String l;
            while ((l = in.readLine()) != null) {
                out.write(line(List.of(l.split("\t", -1)), right));
            }
        }
        Files.deleteIfExists(spool);
        super.writeEnd();
    }

    private String line(List<String> cells, boolean[] alignRight) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            String cell = i < cells.size() ? cells.get(i) : "";
            int pad = widths[i] - length(cell);
            if (i > 0) {
                b.append(GAP);
            }
            if (alignRight[i]) {
                b.append(" ".repeat(pad)).append(cell);
            } else {
                b.append(cell);
                if (i < widths.length - 1) {
                    b.append(" ".repeat(pad));
                }
            }
        }
        return b.append('\n').toString();
    }

    /** Il valore su una riga sola, senza tabulazioni. */
    static String flat(String s) {
        return s.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }

    private static int length(String s) {
        return s.codePointCount(0, s.length());
    }

    private static boolean numeric(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.NUMERIC,
                    Types.REAL, Types.FLOAT, Types.DOUBLE -> true;
            default -> false;
        };
    }

    @Override
    public void close() throws IOException {
        try {
            if (spoolOut != null) {
                spoolOut.close();
            }
            if (spool != null) {
                Files.deleteIfExists(spool);
            }
        } finally {
            super.close();
        }
    }
}
