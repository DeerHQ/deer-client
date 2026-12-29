package deer.client.sql;

import deer.client.sql.ScriptFacts.ColumnUse;
import deer.client.sql.ScriptFacts.NameScope;
import deer.client.sql.ScriptFacts.StatementFacts;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Le informazioni di uno script per i dialetti senza grammatica, dal lexer
 * scritto a mano: le tabelle dopo {@code FROM}, {@code JOIN}, {@code UPDATE},
 * {@code INTO} e le virgole della lista di {@code FROM}, con l'alias; e i nomi
 * di colonna qualificati da un alias o da una tabella dell'istruzione, che
 * vedono tutte le sorgenti dell'istruzione. Le colonne senza qualificatore
 * non si controllano: senza la struttura della query non si sa che cosa vedono.
 */
final class LexerFacts {
    private static final Set<String> CLAUSE_ENDS = Set.of("WHERE", "GROUP", "ORDER", "HAVING", "LIMIT", "UNION",
            "EXCEPT", "INTERSECT", "SET", "VALUES", "ON", "USING", "RETURNING", "WINDOW", "OFFSET", "FETCH");

    private final SqlFlavor flavor;

    LexerFacts(SqlFlavor flavor) {
        this.flavor = flavor;
    }

    ScriptFacts collect(String script) {
        List<StatementFacts> out = new ArrayList<>();
        SqlLexer lexer = new SqlLexer(flavor);
        for (SqlStatement s : new SqlScriptSplitter(flavor).split(script)) {
            List<Token> tokens = new ArrayList<>();
            for (Token t : lexer.tokenize(script.substring(s.start(), s.end()))) {
                if (t.significant()) {
                    tokens.add(new Token(t.type(), t.start() + s.start(), t.end() + s.start(), t.text()));
                }
            }
            out.add(statement(s, tokens));
        }
        return new ScriptFacts(out, List.of(), false);
    }

    private StatementFacts statement(SqlStatement s, List<Token> tokens) {
        List<TableReference> tables = new ArrayList<>();
        boolean inFrom = false;
        int fromDepth = -1;
        String first = tokens.isEmpty() ? "" : tokens.getFirst().text().toUpperCase(Locale.ROOT);
        boolean insert = Set.of("INSERT", "REPLACE", "MERGE", "UPSERT").contains(first);
        // Per ogni parentesi aperta: vero se contiene una sottoquery, falso per una funzione o un elenco.
        java.util.ArrayDeque<Boolean> parens = new java.util.ArrayDeque<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String word = t.text().toUpperCase(Locale.ROOT);
            String previous = i == 0 ? "" : tokens.get(i - 1).text().toUpperCase(Locale.ROOT);
            if (t.text().equals("(")) {
                String next = i + 1 < tokens.size() ? tokens.get(i + 1).text().toUpperCase(Locale.ROOT) : "";
                parens.push(next.equals("SELECT") || next.equals("WITH"));
                continue;
            }
            if (t.text().equals(")")) {
                if (!parens.isEmpty()) {
                    parens.pop();
                }
                if (parens.size() < fromDepth) {
                    inFrom = false;
                }
                continue;
            }
            int depth = parens.size();
            boolean query = parens.isEmpty() || parens.peek();
            if (t.type() == TokenType.KEYWORD && CLAUSE_ENDS.contains(word) && depth == fromDepth) {
                inFrom = false;
            }
            boolean starter = t.type() == TokenType.KEYWORD && query && switch (word) {
                case "FROM" -> !previous.equals("DISTINCT");
                case "JOIN" -> true;
                case "INTO" -> insert;
                case "UPDATE" -> i == 0 || previous.equals(")");
                default -> false;
            };
            boolean comma = inFrom && depth == fromDepth && t.text().equals(",");
            if (!starter && !comma) {
                continue;
            }
            if (word.equals("FROM")) {
                inFrom = true;
                fromDepth = depth;
            }
            TableReference ref = table(tokens, i + 1);
            if (ref != null) {
                tables.add(ref);
            }
        }
        List<ColumnUse> columns = new ArrayList<>();
        NameScope scope = new NameScope(tables, Set.of(), false, Set.of());
        for (int i = 0; i + 2 < tokens.size(); i++) {
            Token q = tokens.get(i);
            if (!isName(q) || !tokens.get(i + 1).text().equals(".") || !isName(tokens.get(i + 2))
                    || i > 0 && tokens.get(i - 1).text().equals(".")
                    || i + 3 < tokens.size() && (tokens.get(i + 3).text().equals(".")
                            || tokens.get(i + 3).text().equals("("))) {
                continue;
            }
            String qualifier = unquote(q.text());
            boolean visible = tables.stream().anyMatch(r -> r.visibleName().equalsIgnoreCase(qualifier));
            boolean declaration = tables.stream().anyMatch(r -> r.start() == q.start());
            if (visible && !declaration) {
                Token c = tokens.get(i + 2);
                columns.add(new ColumnUse(List.of(qualifier, unquote(c.text())), q.start(), c.end(), List.of(scope)));
            }
        }
        return new StatementFacts(s, tables, columns);
    }

    /** La tabella che comincia al token {@code i}: nome, eventuale schema e alias. */
    private TableReference table(List<Token> tokens, int i) {
        if (i >= tokens.size() || !isName(tokens.get(i)) || tokens.get(i).type() == TokenType.KEYWORD) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        int start = tokens.get(i).start();
        int end = tokens.get(i).end();
        parts.add(unquote(tokens.get(i).text()));
        int j = i + 1;
        while (j + 1 < tokens.size() && tokens.get(j).text().equals(".") && isName(tokens.get(j + 1))) {
            parts.add(unquote(tokens.get(j + 1).text()));
            end = tokens.get(j + 1).end();
            j += 2;
        }
        if (j < tokens.size() && tokens.get(j).text().equals("(")) {
            return null; // una funzione che restituisce righe
        }
        int nameEnd = end;
        String aliasSql = null;
        if (j < tokens.size() && tokens.get(j).text().equalsIgnoreCase("AS")) {
            j++;
        }
        if (j < tokens.size() && isName(tokens.get(j)) && tokens.get(j).type() != TokenType.KEYWORD) {
            aliasSql = tokens.get(j).text();
            end = tokens.get(j).end();
        }
        String name = parts.getLast();
        String schema = parts.size() >= 2 ? parts.get(parts.size() - 2) : null;
        String alias = aliasSql == null ? null : unquote(aliasSql);
        return new TableReference(schema, name, alias, TableReference.Kind.TABLE, List.of(), List.of(), start,
                nameEnd, end, aliasSql);
    }

    private static boolean isName(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER
                || t.type() == TokenType.KEYWORD;
    }

    private static String unquote(String text) {
        if (text.length() >= 2 && (text.charAt(0) == '"' || text.charAt(0) == '`' || text.charAt(0) == '[')) {
            return text.substring(1, text.length() - 1);
        }
        return text;
    }
}
