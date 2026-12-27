package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * La forma di una lettura, per decidere se avvisare prima di eseguirla: se
 * limita già le righe, se restituisce una riga sola o poche (aggregati,
 * raggruppamenti) e quali tabelle legge.
 *
 * @param select vero se l'istruzione è una lettura ({@code SELECT}, o {@code WITH} che finisce in una lettura)
 * @param limited vero se fuori dalle parentesi c'è già un limite: {@code LIMIT}, {@code TOP},
 *     {@code FETCH} o {@code ROWNUM}
 * @param aggregated vero se la lettura raggruppa ({@code GROUP BY}) o restituisce solo aggregati
 * @param tables le tabelle nominate dopo {@code FROM} e {@code JOIN} fuori dalle parentesi, in ordine
 */
public record SelectShape(boolean select, boolean limited, boolean aggregated, List<TableName> tables) {
    private static final Set<String> LIMITS = Set.of("LIMIT", "TOP", "FETCH", "ROWNUM");
    private static final Set<String> AGGREGATES = Set.of("COUNT", "SUM", "AVG", "MIN", "MAX");
    private static final Set<String> DML = Set.of("INSERT", "UPDATE", "DELETE", "MERGE");
    private static final Set<String> AFTER_FROM = Set.of("WHERE", "GROUP", "HAVING", "ORDER", "LIMIT", "OFFSET",
            "FETCH", "UNION", "INTERSECT", "EXCEPT", "MINUS", "WINDOW", "FOR", "QUALIFY");

    /** Copia le tabelle. */
    public SelectShape {
        tables = List.copyOf(tables);
    }

    /**
     * Una tabella nominata.
     *
     * @param schema lo schema scritto, senza virgolette, o {@code null}
     * @param name il nome, senza virgolette
     */
    public record TableName(String schema, String name) {}

    /**
     * Vero se la lettura può restituire tutte le righe delle sue tabelle:
     * nessun limite, nessun aggregato.
     *
     * @return vero se conviene avvisare per una tabella grande
     */
    public boolean unbounded() {
        return select && !limited && !aggregated && !tables.isEmpty();
    }

    /**
     * La forma di un'istruzione.
     *
     * @param sql l'istruzione
     * @param flavor il dialetto
     * @return la forma; {@code select} è falso se non è una lettura
     */
    public static SelectShape of(String sql, SqlFlavor flavor) {
        List<Token> tokens = sql == null ? List.of() : new SqlLexer(flavor).tokenize(sql).stream()
                .filter(Token::significant).toList();
        if (tokens.isEmpty()) {
            return new SelectShape(false, false, false, List.of());
        }
        String first = word(tokens.getFirst());
        if (!first.equals("SELECT") && !first.equals("WITH")) {
            return new SelectShape(false, false, false, List.of());
        }
        if (first.equals("WITH") && tokens.stream().anyMatch(t -> DML.contains(word(t)))) {
            // Una CTE che modifica: non è una lettura.
            return new SelectShape(false, false, false, List.of());
        }
        int depth = 0;
        boolean limited = false;
        boolean grouped = false;
        boolean selectSeen = false;
        boolean inList = false;
        boolean listAggregate = false;
        boolean listPlain = false;
        boolean itemStart = false;
        List<TableName> tables = new ArrayList<>();
        boolean expectTable = false;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String w = word(t);
            if (t.text().equals("(")) {
                depth++;
                continue;
            }
            if (t.text().equals(")")) {
                depth--;
                continue;
            }
            if (depth != 0) {
                continue;
            }
            if (DML.contains(w)) {
                return new SelectShape(false, false, false, List.of());
            }
            if (LIMITS.contains(w)) {
                limited = true;
            }
            if (w.equals("GROUP")) {
                grouped = true;
            }
            if (w.equals("SELECT")) {
                selectSeen = true;
                inList = true;
                itemStart = true;
                continue;
            }
            if (inList) {
                if (w.equals("FROM")) {
                    inList = false;
                    expectTable = true;
                    readTable(tokens, i + 1).ifPresent(tables::add);
                    continue;
                }
                if (t.text().equals(",")) {
                    itemStart = true;
                } else if (itemStart && !w.equals("DISTINCT") && !w.equals("ALL") && !w.equals("TOP")) {
                    // Il primo token di una voce: un aggregato dà una riga, il resto una riga per riga.
                    boolean call = i + 1 < tokens.size() && tokens.get(i + 1).text().equals("(");
                    if (AGGREGATES.contains(w) && call) {
                        listAggregate = true;
                    } else {
                        listPlain = true;
                    }
                    itemStart = false;
                }
                continue;
            }
            if (w.equals("FROM") || w.equals("JOIN") || (t.text().equals(",") && expectTable)) {
                expectTable = true;
                if (w.equals("FROM") || w.equals("JOIN") || t.text().equals(",")) {
                    readTable(tokens, i + 1).ifPresent(tables::add);
                }
                continue;
            }
            if (AFTER_FROM.contains(w)) {
                expectTable = false;
            }
        }
        boolean aggregated = grouped || (listAggregate && !listPlain);
        return new SelectShape(selectSeen, limited, aggregated, tables);
    }

    private static Optional<TableName> readTable(List<Token> tokens, int at) {
        if (at >= tokens.size() || !isName(tokens.get(at))) {
            return Optional.empty();
        }
        String a = unquote(tokens.get(at));
        if (at + 2 < tokens.size() && tokens.get(at + 1).text().equals(".") && isName(tokens.get(at + 2))) {
            String b = unquote(tokens.get(at + 2));
            if (at + 4 < tokens.size() && tokens.get(at + 3).text().equals(".") && isName(tokens.get(at + 4))) {
                return Optional.of(new TableName(b, unquote(tokens.get(at + 4))));
            }
            if (at + 3 < tokens.size() && tokens.get(at + 3).text().equals("(")) {
                return Optional.empty();
            }
            return Optional.of(new TableName(a, b));
        }
        if (at + 1 < tokens.size() && tokens.get(at + 1).text().equals("(")) {
            // Una funzione che restituisce righe, non una tabella.
            return Optional.empty();
        }
        return Optional.of(new TableName(null, a));
    }

    private static boolean isName(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }

    private static String unquote(Token t) {
        String s = t.text();
        if (t.type() != TokenType.QUOTED_IDENTIFIER || s.length() < 2) {
            return s;
        }
        char open = s.charAt(0);
        char close = open == '[' ? ']' : open;
        String body = s.substring(1, s.charAt(s.length() - 1) == close ? s.length() - 1 : s.length());
        return open == '[' ? body : body.replace(String.valueOf(close) + close, String.valueOf(close));
    }
}
