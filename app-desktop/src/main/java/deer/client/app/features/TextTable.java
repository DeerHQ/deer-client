package deer.client.app.features;

import deer.client.app.widgets.ValueFormats;
import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Un risultato come testo a colonne fisse, come la modalità «Testo» della
 * griglia di DBeaver:
 *
 * <pre>
 * id | nome  | credito
 * ---+-------+--------
 *  1 | Ada   |      12
 *  3 | Alan  | [NULL]
 * </pre>
 *
 * I numeri sono allineati a destra, {@code NULL} si scrive {@value #NULL_TEXT},
 * gli a capo come {@code ⏎}, e un valore più largo del massimo si tronca con «…».
 */
public final class TextTable {
    /** Il testo di un {@code NULL}. */
    public static final String NULL_TEXT = "[NULL]";
    /** La larghezza massima predefinita di una colonna, in caratteri. */
    public static final int DEFAULT_MAX_WIDTH = 40;
    private static final String SEPARATOR = " | ";
    /** Ogni quante righe si guarda se il testo serve ancora. */
    private static final int STOP_EVERY = 256;

    private TextTable() {}

    /**
     * Il testo del risultato.
     *
     * @param columns le colonne
     * @param rows le righe; una riga più corta ha {@code NULL} in fondo
     * @param maxWidth la larghezza massima di una colonna, almeno 1
     */
    public static String format(List<ColumnInfo> columns, List<List<Object>> rows, int maxWidth) {
        return new Appender(columns, maxWidth).start(rows);
    }

    /**
     * Il testo di un risultato che cresce a pagine. {@link #start} scrive
     * tutto e fissa le larghezze delle colonne; {@link #append} scrive le
     * sole righe nuove, da mettere in fondo, finché nessuna allarga una
     * colonna. Riscrivere tutto a ogni pagina costa in proporzione alle righe
     * già scritte.
     */
    public static final class Appender {
        private final List<ColumnInfo> columns;
        private final int max;
        private final int[] width;
        private final boolean[] right;

        /**
         * @param columns le colonne
         * @param maxWidth la larghezza massima di una colonna, almeno 1
         */
        public Appender(List<ColumnInfo> columns, int maxWidth) {
            this.columns = List.copyOf(columns);
            this.max = Math.max(1, maxWidth);
            this.width = new int[columns.size()];
            this.right = new boolean[columns.size()];
        }

        /** Il testo intero: intestazione e righe. Le larghezze diventano quelle che servono a queste righe. */
        public String start(List<List<Object>> rows) {
            return joined(startLines(rows));
        }

        /** Come {@link #start}, una riga di testo per elemento, senza a capo. */
        public List<String> startLines(List<List<Object>> rows) {
            return startLines(rows, () -> false);
        }

        /**
         * Come {@link #startLines(List)}, ma ogni tanto chiede a {@code stop}
         * se il testo serve ancora: se no lancia {@link CancellationException}
         * e questo oggetto non va più usato.
         */
        List<String> startLines(List<List<Object>> rows, BooleanSupplier stop) {
            int n = columns.size();
            if (n == 0) {
                return new ArrayList<>();
            }
            for (int c = 0; c < n; c++) {
                width[c] = Math.min(max, length(columns.get(c).label()));
                right[c] = isNumeric(columns.get(c).jdbcType());
            }
            List<String[]> cells = cells(rows, stop);
            for (String[] line : cells) {
                for (int c = 0; c < n; c++) {
                    width[c] = Math.max(width[c], Math.min(max, length(line[c])));
                }
            }
            for (int c = 0; c < n; c++) {
                width[c] = Math.max(1, width[c]);
            }
            List<String> lines = new ArrayList<>(cells.size() + 2);
            String[] header = new String[n];
            for (int c = 0; c < n; c++) {
                header[c] = columns.get(c).label();
            }
            lines.add(line(header, width, new boolean[n]));
            StringBuilder rule = new StringBuilder();
            for (int c = 0; c < n; c++) {
                if (c > 0) {
                    rule.append("-+-");
                }
                rule.append("-".repeat(width[c]));
            }
            lines.add(rule.toString());
            for (String[] line : cells) {
                check(stop, lines.size());
                lines.add(line(line, width, right));
            }
            return lines;
        }

        /**
         * Il testo delle righe nuove, da aggiungere in fondo a quello già
         * scritto; {@code null} se un loro valore è più largo della sua
         * colonna: allora le righe di prima cambiano anche loro, e il testo
         * si riscrive con {@link #start} su tutte le righe. Va chiamato dopo
         * {@link #start}.
         */
        public String append(List<List<Object>> rows) {
            List<String> lines = appendLines(rows);
            return lines == null ? null : joined(lines);
        }

        /**
         * Come {@link #append}, una riga di testo per riga data, senza a capo:
         * le righe valgono anche in mezzo a quelle già scritte, perché le
         * larghezze delle colonne restano le stesse. {@code null} se una
         * colonna si allarga.
         */
        public List<String> appendLines(List<List<Object>> rows) {
            int n = columns.size();
            if (n == 0) {
                return new ArrayList<>();
            }
            List<String[]> cells = cells(rows, () -> false);
            for (String[] line : cells) {
                for (int c = 0; c < n; c++) {
                    if (Math.min(max, length(line[c])) > width[c]) {
                        return null;
                    }
                }
            }
            List<String> lines = new ArrayList<>(cells.size());
            for (String[] line : cells) {
                lines.add(line(line, width, right));
            }
            return lines;
        }

        private List<String[]> cells(List<List<Object>> rows, BooleanSupplier stop) {
            int n = columns.size();
            List<String[]> cells = new ArrayList<>(rows.size());
            for (List<Object> row : rows) {
                check(stop, cells.size());
                String[] line = new String[n];
                for (int c = 0; c < n; c++) {
                    Object v = c < row.size() ? row.get(c) : null;
                    line[c] = v == null ? NULL_TEXT : ValueFormats.cellText(v, max + 1);
                }
                cells.add(line);
            }
            return cells;
        }
    }

    private static void check(BooleanSupplier stop, int done) {
        if (done % STOP_EVERY == 0 && stop.getAsBoolean()) {
            throw new CancellationException();
        }
    }

    private static String joined(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private static String line(String[] values, int[] width, boolean[] right) {
        StringBuilder line = new StringBuilder();
        for (int c = 0; c < values.length; c++) {
            if (c > 0) {
                line.append(SEPARATOR);
            }
            String v = fit(values[c], width[c]);
            String pad = " ".repeat(width[c] - length(v));
            boolean alignRight = right[c] && !NULL_TEXT.equals(values[c]);
            line.append(alignRight ? pad + v : v + pad);
        }
        return line.toString().stripTrailing();
    }

    /** Il testo tagliato a {@code width} caratteri, con «…» se è più lungo. */
    static String fit(String text, int width) {
        if (length(text) <= width) {
            return text;
        }
        int end = text.offsetByCodePoints(0, Math.max(0, width - 1));
        return text.substring(0, end) + "…";
    }

    private static int length(String s) {
        return s == null ? 0 : s.codePointCount(0, s.length());
    }

    private static boolean isNumeric(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.REAL, Types.FLOAT, Types.DOUBLE,
                    Types.DECIMAL, Types.NUMERIC -> true;
            default -> false;
        };
    }
}
