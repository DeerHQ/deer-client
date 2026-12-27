package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * La tabella e la condizione di un {@code UPDATE} o {@code DELETE} su una
 * sola tabella: servono a leggere, con la stessa condizione, le righe che
 * l'istruzione tocca, prima e dopo, in una prova senza salvare.
 *
 * <p>Il riconoscimento è prudente: con join, {@code FROM} o {@code USING}
 * aggiuntivi, {@code RETURNING}, {@code ORDER BY}, {@code LIMIT} o
 * {@code WHERE CURRENT OF} restituisce vuoto.
 *
 * @param verb {@code UPDATE} o {@code DELETE}
 * @param table il nome della tabella come è scritto, con schema e virgolette
 * @param alias l'alias come è scritto, o {@code null}
 * @param where la condizione dopo {@code WHERE}, come è scritta; vuota se non c'è
 */
public record DmlTarget(String verb, String table, String alias, String where) {
    /** Le parole che, fuori dalle parentesi, rendono l'istruzione più di una modifica di una tabella. */
    private static final Set<String> FORBIDDEN = Set.of("JOIN", "USING", "RETURNING", "ORDER", "LIMIT", "OUTPUT",
            "FROM", "CURRENT");

    /** Normalizza i campi. */
    public DmlTarget {
        where = where == null ? "" : where.strip();
    }

    /**
     * La lettura delle righe che l'istruzione tocca: {@code SELECT *} dalla
     * stessa tabella, con lo stesso alias e la stessa condizione.
     *
     * @return la lettura
     */
    public String selectSql() {
        return "SELECT * FROM " + table + (alias == null ? "" : " " + alias)
                + (where.isEmpty() ? "" : "\nWHERE " + where);
    }

    /**
     * Riconosce un {@code UPDATE} o {@code DELETE} su una sola tabella.
     *
     * @param sql l'istruzione, anche con commenti e punto e virgola finale
     * @param flavor il dialetto, per leggere stringhe e identificatori
     * @return vuoto se l'istruzione non è una modifica semplice di una tabella
     */
    public static Optional<DmlTarget> parse(String sql, SqlFlavor flavor) {
        if (sql == null || sql.isBlank()) {
            return Optional.empty();
        }
        List<Token> tokens = new ArrayList<>(new SqlLexer(flavor).tokenize(sql).stream()
                .filter(Token::significant).toList());
        while (!tokens.isEmpty() && (tokens.getLast().type() == TokenType.SEMICOLON
                || tokens.getLast().type() == TokenType.SLASH_TERMINATOR)) {
            tokens.removeLast();
        }
        if (tokens.isEmpty()) {
            return Optional.empty();
        }
        String verb = word(tokens.getFirst());
        int i = 1;
        if (verb.equals("DELETE")) {
            if (i < tokens.size() && word(tokens.get(i)).equals("FROM")) {
                i++;
            }
        } else if (!verb.equals("UPDATE")) {
            return Optional.empty();
        }
        if (i < tokens.size() && word(tokens.get(i)).equals("ONLY")) {
            i++;
        }
        // Il nome, eventualmente qualificato.
        if (i >= tokens.size() || !isName(tokens.get(i))) {
            return Optional.empty();
        }
        int nameStart = tokens.get(i).start();
        int nameEnd = tokens.get(i).end();
        i++;
        while (i + 1 < tokens.size() && tokens.get(i).text().equals(".") && isName(tokens.get(i + 1))) {
            nameEnd = tokens.get(i + 1).end();
            i += 2;
        }
        String table = sql.substring(nameStart, nameEnd);
        // L'alias, con o senza AS.
        String alias = null;
        if (i < tokens.size() && word(tokens.get(i)).equals("AS")) {
            i++;
            if (i >= tokens.size() || !isName(tokens.get(i))) {
                return Optional.empty();
            }
            alias = tokens.get(i).text();
            i++;
        } else if (i < tokens.size() && isName(tokens.get(i)) && !word(tokens.get(i)).equals("SET")
                && !word(tokens.get(i)).equals("WHERE")) {
            alias = tokens.get(i).text();
            i++;
        }
        int where = -1;
        if (verb.equals("UPDATE")) {
            if (i >= tokens.size() || !word(tokens.get(i)).equals("SET")) {
                return Optional.empty();
            }
            i++;
        }
        int depth = 0;
        for (int j = i; j < tokens.size(); j++) {
            Token t = tokens.get(j);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                depth--;
            } else if (depth == 0) {
                String w = word(t);
                if (FORBIDDEN.contains(w)) {
                    return Optional.empty();
                }
                if (w.equals("WHERE")) {
                    if (where >= 0) {
                        return Optional.empty();
                    }
                    where = j;
                }
            }
        }
        if (verb.equals("DELETE") && where < 0 && i < tokens.size()) {
            // Dopo la tabella di un DELETE può venire solo il WHERE.
            return Optional.empty();
        }
        if (verb.equals("DELETE") && where >= 0 && where != i) {
            return Optional.empty();
        }
        String condition = "";
        if (where >= 0) {
            if (where + 1 >= tokens.size()) {
                return Optional.empty();
            }
            condition = sql.substring(tokens.get(where + 1).start(), tokens.getLast().end());
        }
        return Optional.of(new DmlTarget(verb, table, alias, condition));
    }

    private static boolean isName(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }
}
