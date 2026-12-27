package deer.client.db.nosql;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Come si mostra in una cella un valore di un documento. */
public final class NoSqlValues {
    /** Oltre questa lunghezza il testo della cella si tronca. */
    public static final int MAX_CELL = 500;

    private NoSqlValues() {}

    /** Il valore come testo breve: gli oggetti e gli array come JSON compatto. */
    public static String display(Object value) {
        String s = render(value, true);
        return s.length() > MAX_CELL ? s.substring(0, MAX_CELL) + "…" : s;
    }

    /** Il nome del tipo da mostrare accanto al valore. */
    public static String typeName(Object value) {
        return switch (value) {
            case null -> "null";
            case TypedValue t -> t.type();
            case Boolean b -> "bool";
            case Integer i -> "int";
            case Long l -> "long";
            case Double d -> "double";
            case BigDecimal d -> "decimal";
            case Number n -> "number";
            case String s -> "string";
            case List<?> l -> "array";
            case Map<?, ?> m -> "object";
            default -> value.getClass().getSimpleName();
        };
    }

    private static String render(Object value, boolean top) {
        return switch (value) {
            case null -> top ? "" : "null";
            case TypedValue t -> top ? t.text() : quote(t.text());
            case String s -> top ? s : quote(s);
            case Double d when d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15 ->
                    String.valueOf(d.longValue()) + ".0";
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case List<?> l -> {
                StringBuilder b = new StringBuilder("[");
                for (Object o : l) {
                    if (b.length() > 1) {
                        b.append(", ");
                    }
                    b.append(render(o, false));
                    if (b.length() > MAX_CELL) {
                        break;
                    }
                }
                yield b.append(']').toString();
            }
            case Map<?, ?> m -> {
                StringBuilder b = new StringBuilder("{");
                for (var e : m.entrySet()) {
                    if (b.length() > 1) {
                        b.append(", ");
                    }
                    b.append(quote(String.valueOf(e.getKey()))).append(": ").append(render(e.getValue(), false));
                    if (b.length() > MAX_CELL) {
                        break;
                    }
                }
                yield b.append('}').toString();
            }
            default -> value.toString();
        };
    }

    private static String quote(String s) {
        return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
    }
}
