package deer.client.db;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Ciò che un indice ha oltre a nome, unicità e colonne. Due indici unici con
 * le stesse colonne e condizioni opposte impongono cose diverse: senza la
 * condizione sembrerebbero uguali.
 *
 * <p>I testi sono quelli del server, quindi valgono solo per il suo motore.
 *
 * @param dialect l'id del plugin che sa riscrivere l'indice; vuoto se si può solo descrivere, per esempio un
 *     vincolo di esclusione di PostgreSQL
 * @param kind le parole prima di {@code INDEX}, per esempio {@code BITMAP} o {@code FULLTEXT}; vuoto se non ce
 *     ne sono
 * @param body ciò che segue la tabella, quando l'elenco delle colonne non basta a riscriverlo: ordine
 *     discendente, espressioni, collazioni, colonne incluse; vuoto altrimenti
 * @param predicate la condizione delle righe che l'indice comprende, senza {@code WHERE}; vuoto se le
 *     comprende tutte
 */
public record IndexDetail(String dialect, String kind, String body, String predicate) {

    /** I testi assenti sono vuoti. */
    public IndexDetail {
        dialect = Objects.requireNonNullElse(dialect, "");
        kind = Objects.requireNonNullElse(kind, "");
        body = Objects.requireNonNullElse(body, "");
        predicate = Objects.requireNonNullElse(predicate, "");
    }

    /** Vero se dell'indice bastano nome, unicità e colonne: si riscrive uguale in ogni motore. */
    public boolean plain() {
        return kind.isEmpty() && body.isEmpty() && predicate.isEmpty();
    }

    /** Vero se il motore con questo id sa ricreare l'indice com'è. */
    public boolean writableBy(String pluginId) {
        return plain() || !dialect.isEmpty() && dialect.equals(pluginId);
    }

    /**
     * Lo stesso indice per un'altra copia dello schema: i tipi e le funzioni
     * di {@code from} nominati nei testi diventano quelli di {@code to}.
     * Senza, la condizione {@code stato = 'nuovo'::progetti.stato} sembrerebbe
     * diversa in ogni schema e userebbe il tipo di quello di partenza.
     *
     * @param to lo schema di arrivo; {@code null} per togliere il nome dello schema, come serve a un confronto
     */
    public IndexDetail moved(String from, String to) {
        return from == null || from.isEmpty() || from.equals(to) || body.isEmpty() && predicate.isEmpty() ? this
                : new IndexDetail(dialect, kind, SqlNames.moved(body, from, to), SqlNames.moved(predicate, from, to));
    }

    /**
     * Legge un {@code CREATE INDEX} scritto dal server.
     *
     * @param dialect l'id del plugin
     * @param flavor le regole lessicali del motore
     * @param sql l'istruzione
     * @param columns quante colonne ha l'indice secondo il catalogo
     * @param defaultMethod il metodo di accesso che il motore usa da solo, per esempio {@code btree}
     * @return il dettaglio, o {@code null} se il testo non ha la forma attesa
     */
    public static IndexDetail parse(String dialect, SqlFlavor flavor, String sql, int columns, String defaultMethod) {
        if (sql == null) {
            return null;
        }
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql).stream()
                .filter(t -> t.type() != TokenType.SEMICOLON).toList();
        List<Token> words = tokens.stream().filter(IndexDetail::meaningful).toList();
        int on = 0;
        while (on < words.size() && !is(words.get(on), "ON")) {
            on++;
        }
        int at = on + 1;
        if (at < words.size() && is(words.get(at), "ONLY") && at + 1 < words.size()
                && !words.get(at + 1).text().equals(".")) {
            at++;
        }
        at++;
        while (at + 1 < words.size() && words.get(at).text().equals(".")) {
            at += 2;
        }
        if (at >= words.size()) {
            return null;
        }
        int where = words.size();
        int depth = 0;
        for (int i = at; i < words.size() && where == words.size(); i++) {
            depth += depthChange(words.get(i));
            if (depth == 0 && is(words.get(i), "WHERE")) {
                where = i;
            }
        }
        if (depth != 0 && where == words.size() || where == words.size() - 1) {
            return null;
        }
        String predicate = where == words.size() ? "" : text(tokens, words.get(where + 1).start(), sql.length());
        int list = at;
        if (is(words.get(at), "USING") && at + 1 < where && is(words.get(at + 1), defaultMethod)) {
            list = at + 2;
        }
        String body = onlyColumns(words.subList(Math.min(list, where), where), columns) ? ""
                : text(tokens, words.get(at).start(), where == words.size() ? sql.length() : words.get(where).start());
        return new IndexDetail(dialect, "", body, predicate);
    }

    /** Vero per {@code (a, b)}: solo nomi, al più con {@code ASC}, e niente dopo la parentesi. */
    private static boolean onlyColumns(List<Token> words, int columns) {
        if (words.size() < 3 || !words.getFirst().text().equals("(") || !words.getLast().text().equals(")")) {
            return false;
        }
        List<List<Token>> items = new ArrayList<>();
        items.add(new ArrayList<>());
        for (Token t : words.subList(1, words.size() - 1)) {
            if (t.text().equals("(") || t.text().equals(")")) {
                return false;
            }
            if (t.text().equals(",")) {
                items.add(new ArrayList<>());
            } else {
                items.getLast().add(t);
            }
        }
        return items.size() == columns && items.stream().allMatch(i -> !i.isEmpty() && name(i.getFirst())
                && (i.size() == 1 || i.size() == 2 && is(i.get(1), "ASC")));
    }

    private static boolean name(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER
                || t.type() == TokenType.KEYWORD;
    }

    /** Il testo tra due posizioni, senza commenti e con uno spazio solo dove ce n'erano di più. */
    private static String text(List<Token> tokens, int from, int to) {
        StringBuilder out = new StringBuilder();
        boolean space = false;
        for (Token t : tokens) {
            if (t.start() < from || t.end() > to) {
                continue;
            }
            if (!meaningful(t)) {
                space = true;
                continue;
            }
            if (space && !out.isEmpty()) {
                out.append(' ');
            }
            space = false;
            out.append(t.text());
        }
        return out.toString();
    }

    private static boolean meaningful(Token t) {
        return t.type() != TokenType.WHITESPACE && t.type() != TokenType.COMMENT;
    }

    private static int depthChange(Token t) {
        return switch (t.text()) {
            case "(" -> 1;
            case ")" -> -1;
            default -> 0;
        };
    }

    private static boolean is(Token t, String word) {
        return t.type() != TokenType.QUOTED_IDENTIFIER && t.type() != TokenType.STRING
                && t.text().equalsIgnoreCase(word);
    }
}
