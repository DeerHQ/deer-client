package deer.client.driver.sqlite;

import deer.client.db.ColumnDef;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Le formule delle colonne calcolate di SQLite. Nessuna {@code PRAGMA} le dice: si leggono dal
 * {@code CREATE TABLE} che SQLite conserva com'è stato scritto.
 */
final class SqliteFormulas {
    private SqliteFormulas() {}

    /**
     * Le tabelle con la formula in {@link ColumnDef#generation()}, per esempio {@code AS (base * 2) VIRTUAL}: non
     * comincia con {@code GENERATED ALWAYS}, perché un altro motore non la prenda per una sua.
     */
    static List<TableInfo> read(Connection connection, List<TableInfo> tables) throws SQLException {
        List<TableInfo> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?")) {
            for (TableInfo t : tables) {
                if (t.columns().stream().noneMatch(ColumnDef::generated)) {
                    out.add(t);
                    continue;
                }
                ps.setString(1, t.table().name());
                try (var rs = ps.executeQuery()) {
                    out.add(rs.next() ? withFormulas(t, of(rs.getString(1))) : t);
                }
            }
        }
        return List.copyOf(out);
    }

    private static TableInfo withFormulas(TableInfo t, Map<String, String> formulas) {
        return new TableInfo(t.table(), t.columns().stream().map(c -> !c.generated() ? c
                : new ColumnDef(c.name(), c.typeName(), c.jdbcType(), c.size(), c.scale(), c.nullable(),
                        c.defaultValue(), c.autoIncrement(), c.comment(), c.ordinal(), true,
                        formulas.getOrDefault(c.name().toLowerCase(Locale.ROOT), ""))).toList(),
                t.primaryKey(), t.foreignKeys(), t.indexes(), t.comment(), t.binaryTextOrder(),
                t.primaryKeyName());
    }

    /** La formula di ogni colonna calcolata, per nome minuscolo, dal testo del {@code CREATE TABLE}. */
    static Map<String, String> of(String sql) {
        Map<String, String> out = new HashMap<>();
        List<Token> tokens = new SqlLexer(SqlFlavor.SQLITE).tokenize(sql).stream().filter(Token::significant).toList();
        int depth = 0;
        String column = null;
        for (int i = 0; i < tokens.size(); i++) {
            String text = tokens.get(i).text();
            if (text.equals("(")) {
                depth++;
            } else if (text.equals(")")) {
                depth--;
            }
            if (depth == 1 && (text.equals("(") || text.equals(",")) && i + 1 < tokens.size()) {
                column = unquoted(tokens.get(++i).text());
            } else if (depth == 1 && text.equalsIgnoreCase("AS") && i + 1 < tokens.size()
                    && tokens.get(i + 1).text().equals("(")) {
                int end = closing(tokens, i + 1);
                boolean stored = end + 1 < tokens.size() && tokens.get(end + 1).text().equalsIgnoreCase("STORED");
                out.put(column.toLowerCase(Locale.ROOT), "AS " + text(tokens.subList(i + 1, end + 1))
                        + (stored ? " STORED" : " VIRTUAL"));
                i = end;
            }
        }
        return out;
    }

    /** L'indice della parentesi che chiude quella in {@code open}. */
    private static int closing(List<Token> tokens, int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            String text = tokens.get(i).text();
            depth += text.equals("(") ? 1 : text.equals(")") ? -1 : 0;
            if (depth == 0) {
                return i;
            }
        }
        return tokens.size() - 1;
    }

    /** I token con gli spazi sempre allo stesso modo e senza commenti: {@code a*2} e {@code a * 2} sono uguali. */
    private static String text(List<Token> tokens) {
        StringBuilder sb = new StringBuilder(tokens.getFirst().text());
        for (int i = 1; i < tokens.size(); i++) {
            Token before = tokens.get(i - 1);
            Token t = tokens.get(i);
            boolean call = t.text().equals("(") && word(before);
            boolean close = List.of("(", ".").contains(before.text()) || List.of(")", ",", ".").contains(t.text());
            // Il lexer divide «||» e «<=» in due.
            boolean operator = t.start() == before.end() && operator(before) && operator(t);
            sb.append(call || close || operator ? "" : " ").append(t.text());
        }
        return sb.toString();
    }

    private static boolean word(Token t) {
        return Character.isLetterOrDigit(t.text().charAt(t.text().length() - 1));
    }

    private static boolean operator(Token t) {
        return t.text().chars().allMatch(c -> "|<>=!-&".indexOf(c) >= 0);
    }

    private static String unquoted(String name) {
        char first = name.charAt(0);
        if (name.length() < 2 || "\"'`[".indexOf(first) < 0) {
            return name;
        }
        String inside = name.substring(1, name.length() - 1);
        return first == '[' ? inside : inside.replace("" + first + first, "" + first);
    }
}
