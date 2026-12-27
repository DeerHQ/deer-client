package deer.client.simulation;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Riconosce le istruzioni i cui numeri si possono riportare alla scala del
 * database vero, dai soli token: vale per ogni dialetto, anche per
 * quelli senza grammatica. È prudente: ciò che non riconosce resta sui
 * numeri del campione.
 *
 * <p>Una lettura si scala solo se è
 * {@code SELECT count(*) | count(colonna) | count(1) [[AS] alias] [, …] FROM tabella [[AS] alias] [WHERE …]},
 * con una sola {@code SELECT}: niente join, sottoquery, {@code GROUP BY},
 * {@code DISTINCT}, finestre, unioni, limiti. Il conteggio di un campione
 * uniforme si moltiplica per il fattore della tabella; una somma, una media
 * o un conteggio su un join no.
 */
final class CountQuery {
    /** Parole che, ovunque siano, tolgono la certezza che il numero sia un conteggio di righe di una tabella. */
    private static final Set<String> UNSAFE = Set.of("JOIN", "GROUP", "HAVING", "DISTINCT", "UNION", "INTERSECT",
            "EXCEPT", "MINUS", "OVER", "FILTER", "LIMIT", "OFFSET", "FETCH", "TOP", "WITH", "WINDOW", "QUALIFY",
            "CONNECT", "TABLESAMPLE", "SAMPLE", "PIVOT", "UNPIVOT", "LATERAL", "APPLY", "INTO");
    private static final Set<String> NOT_ALIAS = Set.of("WHERE", "ORDER", "FOR");

    private CountQuery() {}

    /**
     * Una tabella nominata in un'istruzione.
     *
     * @param schema lo schema scritto, o {@code null}
     * @param name il nome
     */
    record Table(String schema, String name) {}

    /** La tabella di un conteggio che si può scalare; vuoto per ogni altra istruzione. */
    static Optional<Table> table(String sql, SqlFlavor flavor) {
        List<Token> t = tokens(sql, flavor);
        if (t.size() < 6 || !word(t.getFirst(), "SELECT")) {
            return Optional.empty();
        }
        int from = -1;
        for (int i = 1; i < t.size(); i++) {
            String w = upper(t.get(i));
            if (w.equals("SELECT") || UNSAFE.contains(w) || t.get(i).type() == TokenType.SEMICOLON) {
                return Optional.empty();
            }
            if (w.equals("FROM") && from < 0) {
                from = i;
            } else if (w.equals("FROM")) {
                return Optional.empty(); // un secondo FROM: EXTRACT(… FROM …), TRIM(… FROM …), o altro
            }
        }
        if (from < 0 || !counts(t.subList(1, from))) {
            return Optional.empty();
        }
        int j = from + 1;
        List<String> parts = new ArrayList<>();
        if (j >= t.size() || !name(t.get(j))) {
            return Optional.empty();
        }
        parts.add(unquote(t.get(j++)));
        while (j + 1 < t.size() && t.get(j).text().equals(".") && name(t.get(j + 1))) {
            parts.add(unquote(t.get(j + 1)));
            j += 2;
        }
        if (j < t.size() && word(t.get(j), "AS")) {
            j++;
            if (j >= t.size() || !name(t.get(j))) {
                return Optional.empty();
            }
        }
        if (j < t.size() && name(t.get(j)) && !NOT_ALIAS.contains(upper(t.get(j)))) {
            j++;
        }
        // Dopo la tabella solo la fine o un WHERE: una virgola è un join, una parentesi una funzione.
        if (j < t.size() && !word(t.get(j), "WHERE")) {
            return Optional.empty();
        }
        return Optional.of(new Table(parts.size() > 1 ? parts.get(parts.size() - 2) : null, parts.getLast()));
    }

    /** Vero se l'elenco della SELECT è fatto solo di {@code count(…)} semplici. */
    private static boolean counts(List<Token> t) {
        int i = 0;
        while (true) {
            if (i + 3 >= t.size() || !word(t.get(i), "COUNT") || !t.get(i + 1).text().equals("(")) {
                return false;
            }
            i += 2;
            if (t.get(i).text().equals("*") || t.get(i).type() == TokenType.NUMBER) {
                i++;
            } else if (name(t.get(i))) {
                i++;
                while (i + 1 < t.size() && t.get(i).text().equals(".") && name(t.get(i + 1))) {
                    i += 2;
                }
            } else {
                return false;
            }
            if (i >= t.size() || !t.get(i).text().equals(")")) {
                return false;
            }
            i++;
            if (i < t.size() && word(t.get(i), "AS")) {
                i++;
                if (i >= t.size() || !alias(t.get(i))) {
                    return false;
                }
                i++;
            } else if (i < t.size() && alias(t.get(i))) {
                i++;
            }
            if (i == t.size()) {
                return true;
            }
            if (!t.get(i).text().equals(",")) {
                return false;
            }
            i++;
        }
    }

    /** La tabella che un {@code INSERT}, un {@code UPDATE} o un {@code DELETE} modifica; vuoto per il resto. */
    static Optional<Table> target(String sql, SqlFlavor flavor) {
        List<Token> t = tokens(sql, flavor);
        if (t.isEmpty()) {
            return Optional.empty();
        }
        String first = upper(t.getFirst());
        if (!first.equals("INSERT") && !first.equals("UPDATE") && !first.equals("DELETE")) {
            return Optional.empty();
        }
        return TableNames.scan(sql, flavor).stream().findFirst().map(r -> new Table(r.schema(), r.name()));
    }

    /** Vero se l'istruzione è un {@code INSERT} che prende le righe da una lettura, non da {@code VALUES}. */
    static boolean insertFromSelect(String sql, SqlFlavor flavor) {
        List<Token> t = tokens(sql, flavor);
        return !t.isEmpty() && word(t.getFirst(), "INSERT") && t.stream().anyMatch(x -> word(x, "SELECT"));
    }

    /** Vero se l'istruzione comincia con la parola. */
    static boolean startsWith(String sql, SqlFlavor flavor, String keyword) {
        List<Token> t = tokens(sql, flavor);
        return !t.isEmpty() && word(t.getFirst(), keyword);
    }

    private static List<Token> tokens(String sql, SqlFlavor flavor) {
        List<Token> t = new ArrayList<>(new SqlLexer(flavor).tokenize(sql == null ? "" : sql).stream().filter(
                Token::significant).toList());
        while (!t.isEmpty() && (t.getLast().type() == TokenType.SEMICOLON || t.getLast()
                .type() == TokenType.SLASH_TERMINATOR)) {
            t.removeLast();
        }
        return t;
    }

    private static boolean name(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    private static boolean alias(Token t) {
        return name(t) || t.type() == TokenType.STRING;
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
        return t.type() == TokenType.QUOTED_IDENTIFIER && s.length() >= 2 ? s.substring(1, s.length() - 1) : s;
    }
}
