package deer.client.simulation;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.TableReference;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Le tabelle di un'istruzione per i dialetti senza grammatica, dove
 * l'analizzatore non le dà: i nomi dopo {@code FROM}, {@code JOIN},
 * {@code INTO}, {@code UPDATE} e {@code TABLE}, anche nelle sottoquery, e
 * quelli separati da virgole in un {@code FROM}. Una CTE non è una tabella.
 */
final class TableNames {
    private static final Set<String> STARTS = Set.of("FROM", "JOIN", "INTO", "UPDATE", "TABLE");
    private static final Set<String> SKIP = Set.of("IF", "NOT", "EXISTS", "ONLY", "LATERAL");
    private static final Set<String> NOT_ALIAS = Set.of("WHERE", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS",
            "NATURAL", "ON", "USING", "GROUP", "ORDER", "HAVING", "LIMIT", "OFFSET", "FETCH", "UNION", "INTERSECT",
            "EXCEPT", "MINUS", "SET", "VALUES", "SELECT", "WINDOW", "FOR", "OUTER", "QUALIFY", "DEFAULT");

    private TableNames() {}

    static List<TableReference> scan(String sql, SqlFlavor flavor) {
        List<Token> t = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
        List<TableReference> out = new ArrayList<>();
        List<String> ctes = new ArrayList<>();
        for (int i = 0; i < t.size(); i++) {
            // WITH nome AS ( ... ): il nome è una CTE.
            if ((word(t.get(i), "WITH") || t.get(i).text().equals(",")) && i + 2 < t.size() && name(t.get(i + 1))
                    && word(t.get(i + 2), "AS")) {
                ctes.add(unquote(t.get(i + 1)).toLowerCase(Locale.ROOT));
            }
        }
        for (int i = 0; i < t.size(); i++) {
            if (!STARTS.contains(upper(t.get(i)))) {
                continue;
            }
            // Come le grammatiche, cerca le sorgenti del CREATE, non la tabella da creare.
            if (word(t.get(i), "TABLE") && word(t.getFirst(), "CREATE")
                    && (i == 1 || i == 2 && (word(t.get(1), "TEMP") || word(t.get(1), "TEMPORARY")))) {
                continue;
            }
            boolean from = word(t.get(i), "FROM");
            int j = i + 1;
            while (true) {
                while (j < t.size() && SKIP.contains(upper(t.get(j)))) {
                    j++;
                }
                if (j >= t.size() || !name(t.get(j))) {
                    break;
                }
                int start = t.get(j).start();
                List<String> parts = new ArrayList<>();
                parts.add(unquote(t.get(j)));
                j++;
                while (j + 1 < t.size() && t.get(j).text().equals(".") && name(t.get(j + 1))) {
                    parts.add(unquote(t.get(j + 1)));
                    j += 2;
                }
                if (from && j < t.size() && t.get(j).text().equals("(")) {
                    break; // FROM f(...): una funzione, non una tabella
                }
                String table = parts.getLast();
                String schema = parts.size() > 1 ? parts.get(parts.size() - 2) : null;
                if (!ctes.contains(table.toLowerCase(Locale.ROOT))) {
                    out.add(new TableReference(schema, table, null, TableReference.Kind.TABLE, List.of(),
                            List.of(), start, t.get(j - 1).end()));
                }
                if (!from) {
                    break;
                }
                // alias, poi una virgola per la tabella dopo
                if (j < t.size() && word(t.get(j), "AS")) {
                    j++;
                }
                if (j < t.size() && name(t.get(j)) && !NOT_ALIAS.contains(upper(t.get(j)))) {
                    j++;
                }
                if (j < t.size() && t.get(j).text().equals(",")) {
                    j++;
                    continue;
                }
                break;
            }
        }
        return List.copyOf(out);
    }

    /** Il testo da eseguire nel mondo e le tabelle da chiedere al catalogo. */
    record Statement(String text, List<TableReference> tables) {}

    /**
     * SQLite risolve un nome semplice nel primo database collegato che contiene la tabella.
     * Perciò lo schema della scheda serve sia al catalogo sia al testo eseguito nel mondo.
     * Usiamo le posizioni dei nomi, senza toccare alias, CTE, commenti o valori.
     */
    static Statement inSchema(String sql, String schema, List<TableReference> tables, SimulatedWorld world) {
        boolean active = schema != null && !schema.isBlank();
        if (!active && tables.size() < 2) {
            return new Statement(sql, tables);
        }
        TreeSet<Integer> positions = new TreeSet<>();
        Map<TableKey, TableReference> sources = new LinkedHashMap<>();
        for (TableReference ref : tables) {
            // Le tabelle create solo nel mondo restano accessibili per nome.
            if (active && ref.schema() == null && !world.known(new TableKey("main", ref.name()))
                    && !world.known(new TableKey("temp", ref.name()))) {
                positions.add(ref.start());
                ref = new TableReference(schema, ref.name(), ref.alias(), ref.kind(), ref.columns(), ref.expands(),
                        ref.start(), ref.nameEnd(), ref.end(), ref.aliasSql());
            }
            sources.putIfAbsent(new TableKey(ref.schema(), ref.name()), ref);
        }
        if (positions.isEmpty()) {
            return new Statement(sql, List.copyOf(sources.values()));
        }
        StringBuilder text = new StringBuilder(sql);
        String prefix = SimulatedWorld.quote(schema) + ".";
        for (int position : positions.descendingSet()) {
            text.insert(position, prefix);
        }
        return new Statement(text.toString(), List.copyOf(sources.values()));
    }

    private static boolean name(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER
                || t.type() == TokenType.KEYWORD && !NOT_ALIAS.contains(upper(t)) && !STARTS.contains(upper(t))
                        && !SKIP.contains(upper(t)) && !word(t, "AS");
    }

    private static boolean word(Token t, String w) {
        return (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER) && t.text().equalsIgnoreCase(w);
    }

    private static String upper(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER ? t.text().toUpperCase(Locale.ROOT)
                : "";
    }

    private static String unquote(Token t) {
        String s = t.text();
        if (t.type() == TokenType.QUOTED_IDENTIFIER && s.length() >= 2) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
