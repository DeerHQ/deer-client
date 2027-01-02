package deer.client.driver.oracle;

import java.sql.Array;
import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Struct;
import java.util.HexFormat;

/**
 * Oggetti, collezioni e cursori annidati come JSON, con limiti di righe, profondità e lunghezza. Ciò che si taglia
 * è detto da un campo {@code "@tagliato"}; un valore che non si legge dà {@code "@errore"} con il motivo.
 */
final class OracleComposite {
    static final int MAX_ROWS = 100;
    static final int MAX_DEPTH = 8;
    /** Oltre, non si aggiungono altri elementi: il testo deve restare sotto l'anteprima della griglia e valido. */
    static final int MAX_LENGTH = 48 * 1024;
    private static final int MAX_TEXT = 4000;

    private OracleComposite() {}

    /** Il JSON di un valore composto, o {@code null} se il valore è semplice. I cursori si chiudono sempre. */
    static String text(Object value) {
        if (!(value instanceof Struct || value instanceof Array || value instanceof ResultSet)) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        append(out, value, 0);
        return out.toString();
    }

    private static void append(StringBuilder out, Object value, int depth) {
        try {
            switch (value) {
                case null -> out.append("null");
                case ResultSet rs -> cursor(out, rs, depth);
                case Struct s -> struct(out, s, depth);
                case Array a -> array(out, a, depth);
                case Boolean b -> out.append(b);
                case Number n when n.toString().matches("-?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?") -> out.append(n);
                case byte[] bytes -> quote(out, HexFormat.of().formatHex(bytes, 0, Math.min(bytes.length, 64))
                        + (bytes.length > 64 ? "…" : ""));
                case Clob c -> quote(out, c.getSubString(1, (int) Math.min(c.length(), MAX_TEXT + 1L)));
                case SQLXML x -> quote(out, x.getString());
                default -> quote(out, plain(value));
            }
        } catch (SQLException e) {
            out.append("{\"@errore\":");
            quote(out, String.valueOf(e.getMessage()));
            out.append('}');
        }
    }

    private static boolean full(StringBuilder out, int depth) {
        return out.length() > MAX_LENGTH || depth >= MAX_DEPTH;
    }

    private static void struct(StringBuilder out, Struct s, int depth) throws SQLException {
        out.append("{\"@tipo\":");
        quote(out, s.getSQLTypeName());
        Object[] attributes = s.getAttributes();
        ResultSetMetaData names = names(s);
        for (int i = 0; i < attributes.length; i++) {
            if (full(out, depth)) {
                out.append(",\"@tagliato\":").append(attributes.length - i);
                break;
            }
            out.append(',');
            quote(out, names == null ? "ATTR" + (i + 1) : names.getColumnName(i + 1));
            out.append(':');
            append(out, attributes[i], depth + 1);
        }
        out.append('}');
    }

    /** I nomi degli attributi li dà solo il driver di Oracle, che non è fra le dipendenze. */
    private static ResultSetMetaData names(Struct s) {
        try {
            return (ResultSetMetaData) s.getClass().getMethod("getOracleMetaData").invoke(s);
        } catch (ReflectiveOperationException | ClassCastException e) {
            return null;
        }
    }

    private static void array(StringBuilder out, Array a, int depth) throws SQLException {
        Object[] items = (Object[]) a.getArray();
        out.append('[');
        for (int i = 0; i < items.length; i++) {
            if (i > 0) {
                out.append(',');
            }
            if (i >= MAX_ROWS || full(out, depth)) {
                out.append("{\"@tagliato\":").append(items.length - i).append('}');
                break;
            }
            append(out, items[i], depth + 1);
        }
        out.append(']');
    }

    private static void cursor(StringBuilder out, ResultSet rs, int depth) throws SQLException {
        try (rs) {
            ResultSetMetaData meta = rs.getMetaData();
            out.append('[');
            for (int row = 0; rs.next(); row++) {
                if (row > 0) {
                    out.append(',');
                }
                if (row >= MAX_ROWS || full(out, depth)) {
                    out.append("{\"@tagliato\":true}");
                    break;
                }
                out.append('{');
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    out.append(i > 1 ? "," : "");
                    quote(out, meta.getColumnLabel(i));
                    out.append(':');
                    Object cell = rs.getObject(i);
                    append(out, cell, depth + 1);
                }
                out.append('}');
            }
            out.append(']');
        }
    }

    /** I tipi di Oracle, come le date, non hanno un {@code toString} leggibile ma {@code stringValue}. */
    private static String plain(Object value) {
        if (value.getClass().getName().startsWith("oracle.")) {
            try {
                return String.valueOf(value.getClass().getMethod("stringValue").invoke(value));
            } catch (ReflectiveOperationException e) {
                return value.getClass().getSimpleName();
            }
        }
        return value.toString();
    }

    private static void quote(StringBuilder out, String text) {
        String s = text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) + "…" : text;
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"', '\\' -> out.append('\\').append(c);
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
