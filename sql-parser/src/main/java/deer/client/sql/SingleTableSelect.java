package deer.client.sql;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Una {@code SELECT} che legge da una sola tabella, senza join, raggruppamenti
 * né unioni: l'unico caso in cui le righe di un risultato si possono
 * ricondurre a righe di una tabella e quindi modificare.
 *
 * <p>Il riconoscimento è prudente: nel dubbio rifiuta. Una colonna del
 * risultato è riconducibile alla tabella solo se viene da {@code *} o da un
 * nome di colonna scritto così com'è (eventualmente con un alias); le
 * espressioni non lo sono mai.
 *
 * @param schema lo schema scritto davanti alla tabella, o {@code null}
 * @param table il nome della tabella, senza virgolette
 * @param alias l'alias della tabella, o {@code null}
 * @param items le voci dell'elenco della {@code SELECT}, in ordine
 * @param catalog il catalogo scritto davanti allo schema, o {@code null}
 * @param schemaQuoted vero se lo schema è scritto tra virgolette
 * @param tableQuoted vero se la tabella è scritta tra virgolette
 */
public record SingleTableSelect(String schema, String table, String alias, List<Item> items, String catalog,
        boolean schemaQuoted, boolean tableQuoted) {

    /** Le parole che possono seguire la tabella in una lettura semplice. */
    private static final Set<String> AFTER_TABLE = Set.of("WHERE", "ORDER", "LIMIT", "OFFSET", "FETCH", "FOR");
    /** Le parole che, fuori dalle parentesi, fanno del risultato qualcosa di diverso da righe di una tabella. */
    private static final Set<String> FORBIDDEN = Set.of("GROUP", "HAVING", "UNION", "INTERSECT", "EXCEPT", "MINUS",
            "JOIN", "INTO", "WINDOW", "CONNECT", "PIVOT", "UNPIVOT");

    /** Copia le voci. */
    public SingleTableSelect {
        items = List.copyOf(items);
    }

    /** Una voce dell'elenco della {@code SELECT}. */
    public sealed interface Item {}

    /** {@code *} oppure {@code t.*}: tutte le colonne della tabella. */
    public record Star() implements Item {}

    /**
     * Una colonna scritta per nome.
     *
     * @param name il nome della colonna, senza virgolette
     * @param label l'etichetta nel risultato: l'alias, o il nome
     * @param quoted vero se il nome è scritto tra virgolette
     */
    public record Column(String name, String label, boolean quoted) implements Item {
        /** Un nome scritto senza virgolette. */
        public Column(String name, String label) {
            this(name, label, false);
        }
    }

    /**
     * Un'espressione: non si modifica.
     *
     * @param label l'alias scritto, o {@code null} se non c'è
     */
    public record Expression(String label) implements Item {}

    /**
     * Riconosce una lettura da una sola tabella.
     *
     * @param sql il testo dell'istruzione, anche con commenti e punto e virgola finale
     * @param flavor il dialetto, per leggere stringhe e identificatori
     * @return vuoto se l'istruzione non è una {@code SELECT} da una sola tabella
     */
    public static Optional<SingleTableSelect> parse(String sql, SqlFlavor flavor) {
        if (sql == null || sql.isBlank()) {
            return Optional.empty();
        }
        List<Token> tokens = new ArrayList<>(new SqlLexer(flavor).tokenize(sql).stream()
                .filter(Token::significant).toList());
        while (!tokens.isEmpty() && (tokens.getLast().type() == TokenType.SEMICOLON
                || tokens.getLast().type() == TokenType.SLASH_TERMINATOR)) {
            tokens.removeLast();
        }
        if (tokens.isEmpty() || !word(tokens.getFirst()).equals("SELECT")) {
            return Optional.empty();
        }
        int i = 1;
        if (i < tokens.size() && word(tokens.get(i)).equals("ALL")) {
            i++;
        }
        if (i < tokens.size() && (word(tokens.get(i)).equals("DISTINCT") || word(tokens.get(i)).equals("UNIQUE"))) {
            return Optional.empty();
        }
        // TOP n o TOP (n): il limite di righe di alcuni dialetti.
        if (i + 1 < tokens.size() && word(tokens.get(i)).equals("TOP")) {
            i++;
            if (tokens.get(i).text().equals("(")) {
                int close = closing(tokens, i);
                if (close < 0) {
                    return Optional.empty();
                }
                i = close + 1;
            } else if (tokens.get(i).type() == TokenType.NUMBER || tokens.get(i).type() == TokenType.PARAMETER) {
                i++;
            } else {
                return Optional.empty();
            }
        }
        // L'elenco della SELECT, fino al FROM fuori dalle parentesi.
        int from = -1;
        int depth = 0;
        List<List<Token>> rawItems = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (int j = i; j < tokens.size(); j++) {
            Token t = tokens.get(j);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                depth--;
            }
            if (depth == 0 && word(t).equals("FROM")) {
                from = j;
                break;
            }
            if (depth == 0 && t.text().equals(",")) {
                rawItems.add(current);
                current = new ArrayList<>();
            } else {
                current.add(t);
            }
        }
        if (from < 0 || current.isEmpty()) {
            return Optional.empty();
        }
        rawItems.add(current);
        // La tabella: nome, eventualmente qualificato, e l'alias.
        int k = from + 1;
        List<Token> parts = new ArrayList<>();
        while (true) {
            if (k >= tokens.size() || !isName(tokens.get(k))) {
                return Optional.empty();
            }
            parts.add(tokens.get(k));
            k++;
            if (k < tokens.size() && tokens.get(k).text().equals(".")) {
                k++;
            } else {
                break;
            }
        }
        String alias = null;
        if (k < tokens.size() && word(tokens.get(k)).equals("AS")) {
            k++;
            if (k >= tokens.size() || !isName(tokens.get(k))) {
                return Optional.empty();
            }
        }
        if (k < tokens.size() && isName(tokens.get(k)) && !AFTER_TABLE.contains(word(tokens.get(k)))) {
            alias = unquote(tokens.get(k));
            k++;
        }
        if (k < tokens.size() && !AFTER_TABLE.contains(word(tokens.get(k)))) {
            return Optional.empty();
        }
        depth = 0;
        for (int j = k; j < tokens.size(); j++) {
            Token t = tokens.get(j);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                depth--;
            } else if (depth == 0 && FORBIDDEN.contains(word(t))) {
                return Optional.empty();
            } else if (t.type() == TokenType.SEMICOLON) {
                return Optional.empty();
            }
        }
        // Oltre a catalogo, schema e tabella non si sa che cosa siano le parti.
        if (parts.size() > 3) {
            return Optional.empty();
        }
        Token tableToken = parts.getLast();
        Token schemaToken = parts.size() >= 2 ? parts.get(parts.size() - 2) : null;
        String table = unquote(tableToken);
        String schema = schemaToken == null ? null : unquote(schemaToken);
        String catalog = parts.size() == 3 ? unquote(parts.getFirst()) : null;
        List<Item> items = new ArrayList<>();
        for (List<Token> raw : rawItems) {
            items.add(item(raw, table, alias));
        }
        return Optional.of(new SingleTableSelect(schema, table, alias, items, catalog,
                schemaToken != null && schemaToken.type() == TokenType.QUOTED_IDENTIFIER,
                tableToken.type() == TokenType.QUOTED_IDENTIFIER));
    }

    /** Come {@link #sourceColumn(String, List, Collection, IdentifierCase)}, senza sapere come il server legge i nomi. */
    public Optional<String> sourceColumn(String label, List<String> resultLabels, Collection<String> tableColumns) {
        return sourceColumn(label, resultLabels, tableColumns, IdentifierCase.UNKNOWN);
    }

    /**
     * La colonna della tabella da cui viene una colonna del risultato.
     *
     * @param label l'etichetta della colonna nel risultato, come la restituisce il driver
     * @param resultLabels tutte le etichette del risultato, per scartare quelle ripetute
     * @param tableColumns i nomi delle colonne della tabella, come li dà il catalogo
     * @param names come il server legge un nome scritto nella query
     * @return il nome della colonna nel catalogo; vuoto se la colonna è un'espressione,
     *     un'etichetta ripetuta, un nome che la tabella non ha o che può essere di più colonne
     */
    public Optional<String> sourceColumn(String label, List<String> resultLabels, Collection<String> tableColumns,
            IdentifierCase names) {
        if (label == null || resultLabels.stream().filter(l -> l != null && l.equalsIgnoreCase(label)).count() != 1) {
            return Optional.empty();
        }
        List<Column> columns = items.stream().filter(Column.class::isInstance).map(Column.class::cast)
                .filter(c -> c.label().equalsIgnoreCase(label)).toList();
        if (columns.size() > 1) {
            return Optional.empty();
        }
        if (columns.size() == 1) {
            return names.resolve(columns.getFirst().name(), columns.getFirst().quoted(), tableColumns);
        }
        boolean aliasedExpression = items.stream().anyMatch(it -> it instanceof Expression e && e.label() != null
                && e.label().equalsIgnoreCase(label));
        if (aliasedExpression || items.stream().noneMatch(Star.class::isInstance)) {
            return Optional.empty();
        }
        // Con «*» l'etichetta è già il nome della colonna.
        return names.resolve(label, true, tableColumns);
    }

    private static Item item(List<Token> raw, String table, String alias) {
        int n = raw.size();
        if (n == 1 && raw.getFirst().text().equals("*")) {
            return new Star();
        }
        if (n == 3 && isName(raw.getFirst()) && raw.get(1).text().equals(".") && raw.get(2).text().equals("*")) {
            return qualifierMatches(unquote(raw.getFirst()), table, alias) ? new Star() : new Expression(null);
        }
        // Nome, eventualmente qualificato, seguito da [AS] alias.
        int end = n;
        String label = null;
        // Senza AS, un nome finale è un alias solo se chiude un'espressione: non dopo un operatore.
        if (n >= 2 && isName(raw.getLast()) && (word(raw.get(n - 2)).equals("AS")
                || raw.get(n - 2).type() != TokenType.OPERATOR || raw.get(n - 2).text().equals(")"))) {
            label = unquote(raw.getLast());
            end = word(raw.get(n - 2)).equals("AS") ? n - 2 : n - 1;
        }
        List<String> path = new ArrayList<>();
        boolean quoted = false;
        boolean simple = end >= 1 && end % 2 == 1;
        for (int j = 0; simple && j < end; j++) {
            Token t = raw.get(j);
            if (j % 2 == 0 ? !isName(t) : !t.text().equals(".")) {
                simple = false;
            } else if (j % 2 == 0) {
                path.add(unquote(t));
                quoted = t.type() == TokenType.QUOTED_IDENTIFIER;
            }
        }
        if (!simple || path.size() > 3) {
            return new Expression(label);
        }
        if (path.size() >= 2 && !qualifierMatches(path.get(path.size() - 2), table, alias)) {
            return new Expression(label);
        }
        String name = path.getLast();
        return new Column(name, label == null ? name : label, quoted);
    }

    private static boolean qualifierMatches(String qualifier, String table, String alias) {
        return alias != null ? qualifier.equalsIgnoreCase(alias) : qualifier.equalsIgnoreCase(table);
    }

    private static int closing(List<Token> tokens, int open) {
        int depth = 0;
        for (int j = open; j < tokens.size(); j++) {
            if (tokens.get(j).text().equals("(")) {
                depth++;
            } else if (tokens.get(j).text().equals(")") && --depth == 0) {
                return j;
            }
        }
        return -1;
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
