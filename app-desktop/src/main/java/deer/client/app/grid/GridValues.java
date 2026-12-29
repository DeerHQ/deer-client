package deer.client.app.grid;

import deer.client.engine.ValueFormatter;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.Types;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

/**
 * Confronti e conversioni dei valori della griglia, condivisi da filtri,
 * regole di colore e raggruppamento: i numeri si confrontano come numeri,
 * {@code NULL} va in fondo, il resto si confronta come testo senza badare
 * a maiuscole e minuscole.
 */
public final class GridValues {
    private GridValues() {}

    /** Numeri come numeri, {@code NULL} in fondo, il resto come testo. */
    public static final Comparator<Object> ORDER = GridValues::compare;

    /** Confronta due valori con l'ordine di {@link #ORDER}. */
    public static int compare(Object a, Object b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        BigDecimal x = number(a);
        BigDecimal y = number(b);
        if (x != null && y != null && (a instanceof Number || b instanceof Number)) {
            return x.compareTo(y);
        }
        return text(a).compareToIgnoreCase(text(b));
    }

    /** Uguaglianza numerica, binaria per lunghezza e byte letti, o testuale esatta. */
    public static boolean same(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        BinaryIdentity left = binaryIdentity(a);
        BinaryIdentity right = binaryIdentity(b);
        if (left != null || right != null) {
            return Objects.equals(left, right);
        }
        BigDecimal x = number(a);
        BigDecimal y = number(b);
        if (x != null && y != null && (a instanceof Number || b instanceof Number)) {
            return x.compareTo(y) == 0;
        }
        return text(a).equals(text(b));
    }

    /** La lunghezza e tutti i byte letti, anche oltre l'anteprima mostrata. */
    record BinaryIdentity(long length, ByteBuffer bytes) {}

    static BinaryIdentity binaryIdentity(Object value) {
        return switch (value) {
            case byte[] bytes -> new BinaryIdentity(bytes.length, ByteBuffer.wrap(bytes));
            case ValueFormatter.Binary b -> new BinaryIdentity(b.length(), ByteBuffer.wrap(b.head()));
            case null, default -> null;
        };
    }

    /** Il numero rappresentato dal valore, o {@code null} se non è un numero finito. */
    public static BigDecimal number(Object v) {
        if (v instanceof BigDecimal b) {
            return b;
        }
        if (v instanceof Double d && (d.isNaN() || d.isInfinite()) || v instanceof Float f
                && (f.isNaN() || f.isInfinite())) {
            return null;
        }
        if (v instanceof Number || v instanceof String) {
            String s = v.toString().strip();
            if (s.isEmpty() || !looksNumeric(s)) {
                return null;
            }
            try {
                return new BigDecimal(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static boolean looksNumeric(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9' || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E')) {
                return false;
            }
        }
        return true;
    }

    /** Il valore come testo, come lo mostra la griglia ({@code byte[]} in esadecimale). */
    public static String text(Object v) {
        return switch (v) {
            case null -> "";
            case byte[] b -> "0x" + HexFormat.of().formatHex(b);
            default -> v.toString();
        };
    }

    /** Vero se il tipo JDBC è numerico. */
    public static boolean isNumericType(int jdbcType) {
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.NUMERIC,
                    Types.REAL, Types.FLOAT, Types.DOUBLE -> true;
            default -> false;
        };
    }

    /** Vero se il tipo JDBC è binario. */
    public static boolean isBinaryType(int jdbcType) {
        return switch (jdbcType) {
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> true;
            default -> false;
        };
    }

    /**
     * Vero se il valore è binario: {@code byte[]} o l'anteprima binaria letta dal database. Vale anche per
     * un LOB non letto ({@link ValueFormatter.Lob}), anche di testo: come un binario non si modifica nella
     * cella, non si cerca e non si confronta, perché del contenuto c'è solo la dimensione.
     */
    public static boolean isBinary(Object v) {
        return v instanceof byte[] || v instanceof ValueFormatter.Binary || v instanceof ValueFormatter.Lob;
    }

    /** Il testo in minuscolo, per i confronti «contiene». */
    static String lower(Object v) {
        return text(v).toLowerCase(Locale.ROOT);
    }
}
