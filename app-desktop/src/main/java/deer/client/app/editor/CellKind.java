package deer.client.app.editor;

import deer.client.app.grid.GridValues;
import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.Locale;

/**
 * Che cosa contiene una colonna della griglia, deciso una volta per colonna
 * dal tipo JDBC e dal nome del tipo: dice alla cella come mostrare i valori
 * (numeri a destra, UUID in monospace, date nel formato scelto). I controlli sui singoli valori
 * ({@link #isDateTime}, {@link #isUuid}, {@link #looksJson}) guardano pochi
 * caratteri, perché girano a ogni cella che si ridisegna.
 */
enum CellKind {
    NUMBER, UUID, TEMPORAL, TEXT;

    static CellKind of(ColumnInfo info) {
        if (GridValues.isNumericType(info.jdbcType())) {
            return NUMBER;
        }
        String type = info.typeName() == null ? "" : info.typeName().toLowerCase(Locale.ROOT);
        if (type.equals("uuid") || type.equals("uniqueidentifier")) {
            return UUID;
        }
        return switch (info.jdbcType()) {
            case Types.DATE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> TEMPORAL;
            // Un tipo proprio del driver, come datetimeoffset, si riconosce dal nome.
            default -> type.startsWith("date") || type.startsWith("timestamp") ? TEMPORAL : TEXT;
        };
    }

    boolean numeric() {
        return this == NUMBER;
    }

    /** Vero per «2026-01-31 10:00», «2026-01-31T10:00:00.123+01:00» e simili: c'è un'ora da attenuare. */
    static boolean isDateTime(String s) {
        int n = s.length();
        if (n < 16 || n > 40 || s.charAt(4) != '-' || s.charAt(7) != '-' || s.charAt(13) != ':') {
            return false;
        }
        char sep = s.charAt(10);
        if (sep != ' ' && sep != 'T') {
            return false;
        }
        for (int i : new int[] {0, 1, 2, 3, 5, 6, 8, 9, 11, 12, 14, 15}) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Vero per un UUID scritto per esteso: 8-4-4-4-12 cifre esadecimali. */
    static boolean isUuid(String s) {
        if (s.length() != 36) {
            return false;
        }
        for (int i = 0; i < 36; i++) {
            char c = s.charAt(i);
            boolean dash = i == 8 || i == 13 || i == 18 || i == 23;
            if (dash ? c != '-' : Character.digit(c, 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Vero se il testo comincia come un oggetto o un array JSON. */
    static boolean looksJson(String s) {
        for (int i = 0; i < s.length() && i < 16; i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) {
                return (c == '{' || c == '[') && s.length() > 2;
            }
        }
        return false;
    }
}
