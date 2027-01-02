package deer.client.db.catalog;

import deer.client.db.admin.AdminStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Gli aiuti comuni per scrivere le istruzioni dei cataloghi. */
public final class CatalogSql {
    private CatalogSql() {}

    /** Il testo fra apici, raddoppiando quelli che contiene. */
    public static String literal(String text) {
        return "'" + (text == null ? "" : text).replace("'", "''") + "'";
    }

    /** Il nome fra virgolette, come in SQL standard. */
    public static String quoted(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    /** Il nome fra parentesi quadre. */
    public static String bracketed(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    /** Il valore di un campo o di una colonna, che non può mancare. */
    public static String need(Map<String, String> values, String id) {
        String v = values.get(id);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(id);
        }
        return v.strip();
    }

    /** Le righe «nome tipo» di un elenco di colonne; il nome può stare fra virgolette. */
    public static List<String[]> columns(String text) {
        List<String[]> out = new ArrayList<>();
        for (String line : (text == null ? "" : text).split("\\R")) {
            String s = line.strip();
            if (s.endsWith(",")) {
                s = s.substring(0, s.length() - 1).strip();
            }
            if (s.isEmpty()) {
                continue;
            }
            int end = s.startsWith("\"") ? s.indexOf('"', 1) + 1 : s.indexOf(' ');
            if (end <= 0 || end >= s.length()) {
                throw new IllegalArgumentException(s);
            }
            String name = s.substring(0, end).replace("\"", "");
            out.add(new String[] {name, s.substring(end).strip()});
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("columns");
        }
        return out;
    }

    /** Una query con una riga per ogni nome la cui condizione di mancanza è vera: coppie nome e condizione. */
    public static String missing(String from, String... pairs) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            parts.add("SELECT " + literal(pairs[i]) + " AS missing" + from + " WHERE " + pairs[i + 1]);
        }
        return String.join(" UNION ALL ", parts);
    }

    public static List<AdminStatement> one(String sql) {
        return List.of(AdminStatement.of(sql));
    }

    /** Un'istruzione con un segreto: si mostra mascherato e si toglie dagli errori. */
    public static List<AdminStatement> secret(java.util.function.UnaryOperator<String> sql, String secret) {
        String real = literal(secret);
        return List.of(new AdminStatement(sql.apply(real), sql.apply(literal(AdminStatement.MASK)),
                List.of(real, secret)));
    }
}
