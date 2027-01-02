package deer.client.driver.sqlserver;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * La colonna con cui un'istruzione confronta ogni parametro {@code ?}, o a cui lo assegna. Riconosce confronti,
 * {@code IN}, {@code SET} e {@code INSERT … VALUES}; dove non la riconosce dà un nome vuoto.
 */
final class ParameterColumns {
    private static final Set<String> COMPARISONS = Set.of("=", "<", ">", "<>", "!=", "<=", ">=");

    private final List<String> words = new ArrayList<>();

    private ParameterColumns(String sql) {
        for (Token t : new SqlLexer(SqlFlavor.SQLSERVER).tokenize(sql)) {
            if (t.type() == TokenType.COMMENT || t.text().isBlank()) {
                continue;
            }
            // Una stringa può contenere di tutto: non è né un nome né un parametro.
            words.add(t.type() == TokenType.STRING ? "''" : t.text());
        }
    }

    static List<String> of(String sql) {
        ParameterColumns p = new ParameterColumns(sql);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < p.words.size(); i++) {
            if (p.word(i).equals("?")) {
                out.add(p.column(i));
            }
        }
        return out;
    }

    private String word(int i) {
        return i < 0 || i >= words.size() ? "" : words.get(i);
    }

    private String column(int at) {
        if (COMPARISONS.contains(word(at - 1))) {
            int i = at - 1;
            while (COMPARISONS.contains(word(i))) {
                i--;
            }
            return name(i);
        }
        if (COMPARISONS.contains(word(at + 1))) {
            int i = at + 1;
            while (COMPARISONS.contains(word(i))) {
                i++;
            }
            while (word(i + 1).equals(".")) {
                i += 2;
            }
            return name(i);
        }
        return inList(at);
    }

    /** Dentro una parentesi: {@code x IN (…)} o la riga di un {@code VALUES}. */
    private String inList(int at) {
        int position = 0;
        int open = at - 1;
        for (int depth = 0; open >= 0; open--) {
            String w = word(open);
            if (w.equals(")")) {
                depth++;
            } else if (w.equals("(") && depth-- == 0) {
                break;
            } else if (w.equals(",") && depth == 0) {
                position++;
            }
        }
        if (word(open - 1).equalsIgnoreCase("IN")) {
            return name(word(open - 2).equalsIgnoreCase("NOT") ? open - 3 : open - 2);
        }
        int values = open - 1;
        while (values >= 0 && !word(values).equalsIgnoreCase("VALUES")) {
            values--;
        }
        if (values < 1 || !word(values - 1).equals(")")) {
            return "";
        }
        int start = values - 1;
        while (start >= 0 && !word(start).equals("(")) {
            start--;
        }
        int column = start + 1 + position * 2;
        return column < values - 1 ? name(column) : "";
    }

    private String name(int i) {
        String w = word(i);
        if (w.length() > 1 && (w.startsWith("[") && w.endsWith("]") || w.startsWith("\"") && w.endsWith("\""))) {
            return w.substring(1, w.length() - 1).replace(w.startsWith("[") ? "]]" : "\"\"", w.startsWith("[") ? "]" : "\"");
        }
        return !w.isEmpty() && (Character.isLetter(w.charAt(0)) || w.charAt(0) == '_') ? w : "";
    }
}
