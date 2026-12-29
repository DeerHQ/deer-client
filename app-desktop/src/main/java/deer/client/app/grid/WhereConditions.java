package deer.client.app.grid;

import deer.client.db.DatabasePlugin;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * La condizione {@code WHERE} scritta a mano insieme a quelle scelte dal menu
 * della cella. Il campo resta la sola verità: una condizione si aggiunge in
 * {@code AND} a ciò che c'è, e si toglie solo se è ancora uno dei termini di
 * quell'{@code AND}. Non è un parser SQL: distingue stringhe, identificatori,
 * commenti e parentesi quanto basta per trovare {@code AND} e {@code OR} al
 * primo livello.
 */
public final class WhereConditions {
    private WhereConditions() {}

    /**
     * Il testo con {@code condition} aggiunta in {@code AND}; ciò che c'è va tra
     * parentesi se ha un {@code OR} al primo livello.
     *
     * @param backslash vero se nelle stringhe del motore {@code \} fa da escape
     */
    public static String add(String text, String condition, boolean backslash) {
        return add(text, condition, backslash, SqlFlavor.STANDARD);
    }

    /** Aggiunge la condizione riconoscendo le stringhe delimitate da dollari del dialetto. */
    public static String add(String text, String condition, boolean backslash, SqlFlavor flavor) {
        Parsed p = parse(text, backslash, flavor);
        if (p.contains(condition)) {
            return text.strip();
        }
        String code = p.code;
        if (p.or) {
            code = "(" + code + ")";
        }
        String joined = code.isEmpty() ? condition : code + " AND " + condition;
        return p.comment.isEmpty() ? joined : joined + " " + p.comment;
    }

    /** Vero se {@code condition} è il testo intero o uno dei termini del suo {@code AND}. */
    public static boolean contains(String text, String condition, boolean backslash) {
        return contains(text, condition, backslash, SqlFlavor.STANDARD);
    }

    /** Cerca la condizione secondo le regole lessicali del dialetto. */
    public static boolean contains(String text, String condition, boolean backslash, SqlFlavor flavor) {
        return parse(text, backslash, flavor).contains(condition);
    }

    /** Il testo senza i termini uguali a una di {@code conditions}; il resto resta com'è scritto. */
    public static String remove(String text, Collection<String> conditions, boolean backslash) {
        return remove(text, conditions, backslash, SqlFlavor.STANDARD);
    }

    /** Toglie le condizioni secondo le regole lessicali del dialetto. */
    public static String remove(String text, Collection<String> conditions, boolean backslash, SqlFlavor flavor) {
        Parsed p = parse(text, backslash, flavor);
        StringBuilder out = new StringBuilder();
        boolean removed = false;
        int previousEnd = 0;
        for (int[] term : p.terms) {
            String value = p.code.substring(term[0], term[1]).strip();
            if (conditions.contains(value)) {
                removed = true;
            } else {
                if (!out.isEmpty()) {
                    out.append(p.code, previousEnd, term[0]);
                }
                out.append(p.code, term[0], term[1]);
            }
            previousEnd = term[1];
        }
        String rest = out.toString().strip();
        if (removed && rest.startsWith("(") && rest.endsWith(")")) {
            // Le parentesi messe da add per l'OR non servono più.
            Parsed inner = parse(rest.substring(1, rest.length() - 1), backslash, flavor);
            if (inner.balanced && inner.or) {
                rest = inner.code;
            }
        }
        if (p.comment.isEmpty() || rest.isEmpty()) {
            return rest;
        }
        return rest + " " + p.comment;
    }

    /** {@code code} senza il commento di riga finale; {@code terms} sono i termini dell'AND in {@code code}. */
    private record Parsed(String code, String comment, List<int[]> terms, boolean or, boolean balanced) {
        boolean contains(String condition) {
            return terms.stream().anyMatch(t -> code.substring(t[0], t[1]).strip().equals(condition));
        }
    }

    private static Parsed parse(String text, boolean backslash, SqlFlavor flavor) {
        String s = DatabasePlugin.stripKeyword(text, "WHERE");
        SqlLexer dollarLexer = flavor.dollarQuotes() ? new SqlLexer(flavor) : null;
        List<int[]> operators = new ArrayList<>();
        boolean or = false;
        boolean balanced = true;
        int depth = 0;
        int end = s.length();
        int i = 0;
        while (i < end) {
            char c = s.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                char close = c == '[' ? ']' : c;
                int j = i + 1;
                while (j < s.length() && s.charAt(j) != close) {
                    j += backslash && close != ']' && s.charAt(j) == '\\' ? 2 : 1;
                }
                // Un apice raddoppiato chiude e riapre: non cambia niente.
                i = j + 1;
            } else if (c == '$' && dollarLexer != null) {
                var token = dollarLexer.cursor(s, i);
                token.next();
                i = token.end();
            } else if (s.startsWith("--", i)) {
                end = i;
            } else if (s.startsWith("/*", i)) {
                int j = s.indexOf("*/", i + 2);
                i = j < 0 ? s.length() : j + 2;
            } else if (c == '(') {
                depth++;
                i++;
            } else if (c == ')') {
                depth--;
                balanced &= depth >= 0;
                i++;
            } else if (s.startsWith("||", i)) {
                or |= depth == 0;
                i += 2;
            } else if (wordPart(c, false)) {
                int j = i + 1;
                while (j < s.length() && wordPart(s.charAt(j), dollarLexer != null)) {
                    j++;
                }
                String word = s.substring(i, j);
                if (depth == 0 && word.equalsIgnoreCase("AND")) {
                    operators.add(new int[] {i, j});
                } else if (depth == 0 && (word.equalsIgnoreCase("OR") || word.equalsIgnoreCase("XOR"))) {
                    or = true;
                }
                i = j;
            } else {
                i++;
            }
        }
        String code = s.substring(0, end).strip();
        List<int[]> terms = new ArrayList<>();
        int from = 0;
        if (!or) {
            for (int[] op : operators) {
                terms.add(new int[] {from, op[0]});
                from = op[1];
            }
        }
        if (!code.isEmpty()) {
            terms.add(new int[] {from, code.length()});
        }
        return new Parsed(code, s.substring(end), terms, or, balanced && depth == 0);
    }

    private static boolean wordPart(char c, boolean dollarQuotes) {
        return Character.isLetterOrDigit(c) || c == '_' || (dollarQuotes && c == '$');
    }
}
